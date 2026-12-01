#pragma once

#include <QByteArray>
#include <QJsonObject>
#include <QString>
#include <functional>

// Run a function on a new background thread (the thread deletes itself when done).
void runInBackground(std::function<void()> fn);
// Queue a function to run on the GUI thread.
void runOnMain(std::function<void()> fn);

QString sha1Hex(const QByteArray& data);
QString sha1OfFile(const QString& path);

QJsonObject readJsonFile(const QString& path, bool* ok = nullptr);
// Moves a file or folder to the desktop's trash.
bool moveToTrash(const QString& path, QString& err);

bool writeJsonFile(const QString& path, const QJsonObject& obj);
