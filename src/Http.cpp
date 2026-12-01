#include "Http.h"
#include "Common.h"

#include <QDir>
#include <QEventLoop>
#include <QFile>
#include <QFileInfo>
#include <QJsonDocument>
#include <QNetworkAccessManager>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QSaveFile>
#include <QSet>
#include <QTimer>
#include <chrono>

using namespace std::chrono_literals;

static const QByteArray kUserAgent = "ObsidianClient/1.0";
static std::atomic_bool g_cancelAll{false};

void Http::cancelAll()
{
    g_cancelAll = true;
}

QJsonObject HttpResponse::json() const
{
    return QJsonDocument::fromJson(body).object();
}

QString HttpResponse::errorText() const
{
    if (status == 0)
        return networkError.isEmpty() ? QStringLiteral("network error") : networkError;
    QString snippet = QString::fromUtf8(body.left(300)).trimmed();
    return QStringLiteral("HTTP %1%2").arg(status).arg(snippet.isEmpty() ? QString() : ": " + snippet);
}

HttpResponse Http::send(const QByteArray& method, const QUrl& url, const QByteArray& body,
                        const HttpHeaders& headers)
{
    QNetworkAccessManager nam;
    QNetworkRequest req(url);
    req.setHeader(QNetworkRequest::UserAgentHeader, kUserAgent);
    req.setTransferTimeout(30000ms);
    for (const auto& h : headers)
        req.setRawHeader(h.first, h.second);

    QNetworkReply* reply = nam.sendCustomRequest(req, method, body);
    QEventLoop loop;
    QObject::connect(reply, &QNetworkReply::finished, &loop, &QEventLoop::quit);
    QTimer abort;
    QObject::connect(&abort, &QTimer::timeout, reply, [reply] {
        if (g_cancelAll)
            reply->abort();
    });
    abort.start(100);
    loop.exec();

    HttpResponse r;
    r.status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    r.body = reply->readAll();
    if (r.status == 0)
        r.networkError = reply->errorString();
    reply->deleteLater();
    return r;
}

HttpResponse Http::get(const QUrl& url, const HttpHeaders& headers)
{
    return send("GET", url, {}, headers);
}

HttpResponse Http::postJson(const QUrl& url, const QJsonObject& body, const HttpHeaders& headers)
{
    HttpHeaders h = headers;
    h.append(qMakePair(QByteArray("Content-Type"), QByteArray("application/json")));
    h.append(qMakePair(QByteArray("Accept"), QByteArray("application/json")));
    return send("POST", url, QJsonDocument(body).toJson(QJsonDocument::Compact), h);
}

HttpResponse Http::postForm(const QUrl& url, const QList<QPair<QString, QString>>& fields)
{
    QByteArray body;
    for (const auto& f : fields) {
        if (!body.isEmpty())
            body += '&';
        body += QUrl::toPercentEncoding(f.first) + '=' + QUrl::toPercentEncoding(f.second);
    }
    return send("POST", url, body, {{"Content-Type", "application/x-www-form-urlencoded"}});
}

// ---------------------------------------------------------------------------

static std::atomic_int g_fetched{0};

int Downloader::fetched()
{
    return g_fetched;
}

static bool upToDate(const DownloadTask& t, bool verify)
{
    QFileInfo fi(t.path);
    if (!fi.isFile())
        return false;
    if (t.size >= 0 && (fi.size() != t.size || !verify || t.sha1.isEmpty()))
        return fi.size() == t.size;
    if (!t.sha1.isEmpty())
        return sha1OfFile(t.path).compare(t.sha1, Qt::CaseInsensitive) == 0;
    return true;
}

bool Downloader::run(const QList<DownloadTask>& input, const ProgressFn& progress, QString& error,
                     const std::atomic_bool* cancel, int parallel, bool verify)
{
    QList<DownloadTask> todo;
    QSet<QString> seen;
    auto cancelled = [&] { return g_cancelAll || (cancel && cancel->load()); };
    int checked = 0;
    for (const auto& t : input) {
        if (cancelled()) {
            error = QStringLiteral("Cancelled");
            return false;
        }
        if (verify && progress && checked++ % 50 == 0)
            progress(checked - 1, int(input.size()));
        if (seen.contains(t.path))
            continue;
        seen.insert(t.path);
        if (!upToDate(t, verify))
            todo.push_back(t);
    }

    const int total = todo.size();
    if (progress)
        progress(0, total);
    if (total == 0)
        return true;

    QNetworkAccessManager nam;
    QEventLoop loop;
    int next = 0, active = 0, done = 0;
    bool failed = false;

    std::function<void(int, int)> start;
    auto pump = [&] {
        while (!failed && !cancelled() && active < parallel && next < total)
            start(next++, 0);
        if (active == 0 && (failed || cancelled() || next >= total))
            loop.quit();
    };

    start = [&](int idx, int attempt) {
        QNetworkRequest req{QUrl(todo[idx].url)};
        req.setHeader(QNetworkRequest::UserAgentHeader, kUserAgent);
        req.setTransferTimeout(60000ms);
        QNetworkReply* r = nam.get(req);
        ++active;
        auto* abort = new QTimer(r);
        QObject::connect(abort, &QTimer::timeout, r, [r, cancelled] {
            if (cancelled())
                r->abort();
        });
        abort->start(100);
        QObject::connect(r, &QNetworkReply::finished, &loop, [&, r, idx, attempt] {
            --active;
            r->deleteLater();
            const DownloadTask& t = todo[idx];
            QString why;
            QByteArray data;
            if (r->error() != QNetworkReply::NoError) {
                why = r->errorString();
            } else {
                data = r->readAll();
                if (!t.sha1.isEmpty() && sha1Hex(data).compare(t.sha1, Qt::CaseInsensitive) != 0)
                    why = QStringLiteral("checksum mismatch");
            }
            if (why.isEmpty()) {
                QDir().mkpath(QFileInfo(t.path).absolutePath());
                QSaveFile f(t.path);
                if (!f.open(QIODevice::WriteOnly) || f.write(data) != data.size() || !f.commit())
                    why = QStringLiteral("cannot write %1").arg(t.path);
                else if (t.executable)
                    QFile::setPermissions(t.path, QFile::permissions(t.path) | QFile::ExeOwner
                                                      | QFile::ExeGroup | QFile::ExeOther);
            }
            if (!why.isEmpty()) {
                if (attempt < 3 && !cancelled() && !failed) {
                    start(idx, attempt + 1);
                    return;
                }
                if (!failed) {
                    failed = true;
                    error = QStringLiteral("Failed to download %1: %2").arg(t.url, why);
                }
            } else {
                ++done;
                ++g_fetched;
                if (progress)
                    progress(done, total);
            }
            pump();
        });
    };

    pump();
    if (active > 0) // a quit() before exec() would be lost
        loop.exec();

    if (cancelled() && !failed) {
        error = QStringLiteral("Cancelled");
        return false;
    }
    return !failed;
}
