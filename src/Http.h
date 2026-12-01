#pragma once

// Blocking HTTP helpers. Call these from background threads only.

#include <QByteArray>
#include <QJsonObject>
#include <QList>
#include <QPair>
#include <QString>
#include <QUrl>
#include <atomic>
#include <functional>

using HttpHeaders = QList<QPair<QByteArray, QByteArray>>;

struct HttpResponse {
    int status = 0;
    QByteArray body;
    QString networkError;

    bool ok() const { return status >= 200 && status < 300; }
    QJsonObject json() const;
    QString errorText() const; // human readable description of a failure
};

namespace Http {
// Aborts running requests and fails new ones (an update gives way to a game start).
void cancelAll();
HttpResponse send(const QByteArray& method, const QUrl& url, const QByteArray& body = {},
                  const HttpHeaders& headers = {});
HttpResponse get(const QUrl& url, const HttpHeaders& headers = {});
HttpResponse postJson(const QUrl& url, const QJsonObject& body, const HttpHeaders& headers = {});
HttpResponse postForm(const QUrl& url, const QList<QPair<QString, QString>>& fields);
}

struct DownloadTask {
    QString url;
    QString path;
    QString sha1;      // optional
    qint64 size = -1;  // optional
    bool executable = false;
};

namespace Downloader {
using ProgressFn = std::function<void(int done, int total)>;
// Downloads every task whose file is missing or outdated, in parallel. Blocking.
bool run(const QList<DownloadTask>& tasks, const ProgressFn& progress, QString& error,
         const std::atomic_bool* cancel = nullptr, int parallel = 16, bool verify = false);
// verify: files that are there are checked against their checksum, not only their size.
// Files downloaded so far by this process.
int fetched();
}
