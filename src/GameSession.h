#pragma once

#include "GameInstaller.h"

#include <QObject>
#include <QStringList>

class QProcess;

// One running Minecraft process and its log.
class GameSession : public QObject {
    Q_OBJECT
public:
    GameSession(const QString& instanceId, QObject* parent = nullptr);
    ~GameSession() override;

    void start(const LaunchCommand& cmd, const QString& secretToMask);
    void stop();
    bool isRunning() const;
    void info(const QString& text) { emitLine(text); }
    QString instanceId() const { return m_instanceId; }
    const QStringList& lines() const { return m_lines; }
    qint64 startedAt() const { return m_startedAt; }

signals:
    void line(const QString& text);
    void started();
    void finished(int exitCode, qint64 secondsPlayed);

private:
    void handleOutput(const QString& chunk);
    void emitLine(const QString& text);

    QString m_instanceId;
    QProcess* m_proc;
    QString m_buf;
    QStringList m_lines;
    qint64 m_startedAt = 0;
};
