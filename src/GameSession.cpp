#include "GameSession.h"

#include <QDateTime>
#include <QHash>
#include <QProcess>
#include <QRegularExpression>
#include <cstring>

GameSession::GameSession(const QString& instanceId, QObject* parent)
    : QObject(parent), m_instanceId(instanceId), m_proc(new QProcess(this))
{
    m_proc->setProcessChannelMode(QProcess::MergedChannels);
    connect(m_proc, &QProcess::readyRead, this, [this] { handleOutput(QString::fromLocal8Bit(m_proc->readAll())); });
    connect(m_proc, &QProcess::started, this, [this] {
        m_startedAt = QDateTime::currentSecsSinceEpoch();
        emit started();
    });
    connect(m_proc, &QProcess::errorOccurred, this, [this](QProcess::ProcessError e) {
        if (e == QProcess::FailedToStart) {
            emitLine("ERROR: could not start Java: " + m_proc->errorString());
            emit finished(-1, 0);
        }
    });
    connect(m_proc, &QProcess::finished, this, [this](int code, QProcess::ExitStatus) {
        if (!m_buf.trimmed().isEmpty())
            emitLine(m_buf.trimmed());
        m_buf.clear();
        emitLine(QStringLiteral("— Game exited with code %1 —").arg(code));
        emit finished(code, m_startedAt ? QDateTime::currentSecsSinceEpoch() - m_startedAt : 0);
    });
}

GameSession::~GameSession()
{
    if (isRunning()) {
        m_proc->terminate();
        if (!m_proc->waitForFinished(5000))
            m_proc->kill();
    }
}

void GameSession::start(const LaunchCommand& cmd, const QString& secret)
{
    QString shown = cmd.program + " " + cmd.args.join(' ');
    if (!secret.isEmpty())
        shown.replace(secret, "<access token>");
    emitLine("Launching: " + shown);
    m_proc->setProgram(cmd.program);
    m_proc->setArguments(cmd.args);
    m_proc->setWorkingDirectory(cmd.workDir);
    m_proc->start();
}

void GameSession::stop()
{
    if (!isRunning())
        return;
    m_proc->terminate();
    if (!m_proc->waitForFinished(4000))
        m_proc->kill();
}

bool GameSession::isRunning() const
{
    return m_proc->state() != QProcess::NotRunning;
}

void GameSession::emitLine(const QString& text)
{
    m_lines << text;
    if (m_lines.size() > 8000)
        m_lines.remove(0, 1000);
    emit line(text);
}

// Minecraft's logging config prints log4j XML events; turn them into readable lines.
void GameSession::handleOutput(const QString& chunk)
{
    static const QRegularExpression attrRe(R"re((\w+)="([^"]*)")re");
    static const QRegularExpression cdataRe(R"re(<log4j:(Message|Throwable)><!\[CDATA\[(.*?)\]\]></log4j:\1>)re",
                                            QRegularExpression::DotMatchesEverythingOption);
    m_buf += chunk;
    while (!m_buf.isEmpty()) {
        const int evStart = m_buf.indexOf("<log4j:Event");
        if (evStart == 0 || (evStart > 0 && m_buf.left(evStart).trimmed().isEmpty())) {
            const int evEnd = m_buf.indexOf("</log4j:Event>", evStart);
            if (evEnd < 0)
                return; // wait for the rest of the event
            const QString ev = m_buf.mid(evStart, evEnd - evStart);
            m_buf.remove(0, evEnd + int(strlen("</log4j:Event>")));

            const QString header = ev.left(ev.indexOf('>'));
            QHash<QString, QString> attrs;
            for (auto it = attrRe.globalMatch(header); it.hasNext();) {
                auto m = it.next();
                attrs.insert(m.captured(1), m.captured(2));
            }
            const QString time = QDateTime::fromMSecsSinceEpoch(attrs.value("timestamp").toLongLong()).toString("HH:mm:ss");
            QString text;
            for (auto it = cdataRe.globalMatch(ev); it.hasNext();)
                text += (text.isEmpty() ? "" : "\n") + it.next().captured(2).trimmed();
            emitLine(QStringLiteral("[%1] [%2/%3]: %4").arg(time, attrs.value("thread"), attrs.value("level"), text));
            continue;
        }
        const int cut = evStart > 0 ? evStart : m_buf.lastIndexOf('\n') + 1;
        if (cut <= 0)
            return;
        for (QString l : m_buf.left(cut).split('\n', Qt::SkipEmptyParts)) {
            if (l.endsWith('\r'))
                l.chop(1);
            if (!l.trimmed().isEmpty())
                emitLine(l);
        }
        m_buf.remove(0, cut);
    }
}
