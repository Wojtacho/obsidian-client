#include "QuickPlay.h"
#include "Art.h"
#include "Common.h"
#include "MicrosoftAuth.h"
#include "Modrinth.h"
#include "Theme.h"

#include <QApplication>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QKeyEvent>
#include <QMessageBox>
#include <QMouseEvent>
#include <QPainter>
#include <QPainterPath>
#include <QProcess>
#include <QPushButton>
#include <QSaveFile>
#include <QScreen>
#include <QStandardPaths>
#include <QTimer>
#include <QWidget>
#include <cstdio>

namespace {

const QString kTokenPlaceholder = QStringLiteral("${obsidian_access_token}");
const QString kCommandFile = QStringLiteral("/.obsidian-launch.json");
const QString kCoreKey = QStringLiteral("obsidian-core");
const QString kCoreFile = QStringLiteral("obsidian-core.jar");

// Shown the instant the shortcut is clicked, until Minecraft opens its own window.
class LoadingWindow : public QWidget {
public:
    explicit LoadingWindow(const Instance& inst)
    {
        setWindowTitle(inst.name.isEmpty() ? QStringLiteral("Obsidian Client") : inst.name);
        setWindowIcon(QIcon(Theme::logo(64)));
        setWindowFlag(Qt::FramelessWindowHint);
        setAttribute(Qt::WA_OpaquePaintEvent);
        setFixedSize(854, 480); // Minecraft's default window size, so the hand-over looks seamless
        if (QScreen* s = QGuiApplication::primaryScreen())
            move(s->availableGeometry().center() - rect().center());
        m_title = inst.name;
        m_art = inst.id.isEmpty() ? Art::scene(0x0B51D1A0u, 268, true) : Art::forInstance(inst);
        m_status = QStringLiteral("Starting…");
        m_timer.setInterval(16);
        QObject::connect(&m_timer, &QTimer::timeout, [this] { tick(); });
        m_timer.start();
        m_clock.start();
    }

    void setStatus(const QString& s)
    {
        m_status = s;
        update();
    }
    // Real progress from the game's log; the bar also creeps forward on its own using the
    // previous start-up time so it never looks stuck.
    void setStage(double target) { m_stage = qMax(m_stage, target); }
    void setExpectedMs(qint64 ms) { m_expectedMs = ms; }
    void restartClock() { m_clock.restart(); }
    std::function<void()> onCancel;

protected:
    void paintEvent(QPaintEvent*) override
    {
        QPainter p(this);
        p.setRenderHint(QPainter::Antialiasing);
        p.drawPixmap(rect(), Art::cover(m_art, size(), devicePixelRatioF()));
        p.fillRect(rect(), QColor(10, 8, 14, 150));
        QRadialGradient vignette(rect().center(), width() * 0.7);
        vignette.setColorAt(0, QColor(10, 8, 14, 0));
        vignette.setColorAt(1, QColor(10, 8, 14, 200));
        p.fillRect(rect(), vignette);

        const int logo = 88;
        p.drawPixmap(QRect((width() - logo) / 2, 120, logo, logo), Theme::logo(logo));
        QFont f = font();
        f.setPointSizeF(22);
        f.setWeight(QFont::Bold);
        p.setFont(f);
        p.setPen(Qt::white);
        p.drawText(QRect(0, 222, width(), 40), Qt::AlignCenter, m_title);

        const QRectF bar((width() - 360) / 2.0, 290, 360, 6);
        p.setPen(Qt::NoPen);
        p.setBrush(QColor(255, 255, 255, 40));
        p.drawRoundedRect(bar, 3, 3);
        p.setBrush(QColor("#9068ff"));
        p.drawRoundedRect(QRectF(bar.left(), bar.top(), bar.width() * m_shown, bar.height()), 3, 3);

        QFont sf = font();
        sf.setPointSizeF(10);
        p.setFont(sf);
        p.setPen(QColor(236, 232, 245, 190));
        p.drawText(QRect(0, 306, width(), 24), Qt::AlignCenter, m_status);

        // Close button (cancels the launch).
        p.setPen(QPen(QColor(255, 255, 255, m_hoverClose ? 230 : 120), 1.8));
        const QPointF c(width() - 24, 24);
        p.drawLine(c + QPointF(-5, -5), c + QPointF(5, 5));
        p.drawLine(c + QPointF(5, -5), c + QPointF(-5, 5));
    }

    void mouseMoveEvent(QMouseEvent* e) override
    {
        const bool h = closeRect().contains(e->position().toPoint());
        if (h != m_hoverClose) {
            m_hoverClose = h;
            update();
        }
    }
    void mouseReleaseEvent(QMouseEvent* e) override
    {
        if (closeRect().contains(e->position().toPoint()) && onCancel)
            onCancel();
    }
    void keyPressEvent(QKeyEvent* e) override
    {
        if (e->key() == Qt::Key_Escape && onCancel)
            onCancel();
    }

private:
    QRect closeRect() const { return QRect(width() - 44, 4, 40, 40); }
    void tick()
    {
        double target = m_stage;
        if (m_expectedMs > 0) // time-based estimate, capped so it never claims to be done
            target = qMax(target, qMin(0.92, 0.95 * double(m_clock.elapsed()) / double(m_expectedMs)));
        const double next = m_shown + (target - m_shown) * 0.12;
        if (qAbs(next - m_shown) > 0.0005) {
            m_shown = next;
            update();
        }
    }

    QImage m_art;
    QString m_title, m_status;
    double m_stage = 0.02, m_shown = 0;
    qint64 m_expectedMs = 0;
    bool m_hoverClose = false;
    QTimer m_timer;
    QElapsedTimer m_clock;
};

// OBSIDIAN_TRACE=1 prints timestamps (ms since epoch) of each step, to measure start-up speed.
void trace(const char* what)
{
    static const bool on = qEnvironmentVariableIsSet("OBSIDIAN_TRACE");
    if (on)
        fprintf(stderr, "[trace] %lld %s\n", QDateTime::currentMSecsSinceEpoch(), what);
}

QString commandPath(const Instance& inst)
{
    return inst.dir + kCommandFile;
}

void showError(QWidget* parent, const QString& text)
{
    QMessageBox box(QMessageBox::Warning, "Obsidian Client", text, QMessageBox::Close, parent);
    QPushButton* open = box.addButton("Open Obsidian Client", QMessageBox::AcceptRole);
    box.exec();
    if (box.clickedButton() == open)
        QProcess::startDetached(QCoreApplication::applicationFilePath(), {});
}

QString logTail(const Instance& inst, int lines)
{
    QFile f(inst.dir + "/logs/latest.log");
    if (!f.open(QIODevice::ReadOnly))
        return {};
    const QStringList all = QString::fromUtf8(f.readAll()).split('\n');
    return all.mid(qMax(0, int(all.size()) - lines)).join('\n');
}

} // namespace

// ---------------------------------------------------------------- command cache

QString QuickPlay::fingerprint(const Instance& inst, const LauncherSettings& s, const Account& acc)
{
    const QStringList parts = {QCoreApplication::applicationVersion(), inst.mcVersion, inst.loader, inst.loaderVersion,
                               s.gameDir, s.javaPath, QString::number(s.memoryMb), s.extraJvmArgs, acc.type,
                               acc.username, acc.uuid, acc.xuid};
    return QString::fromLatin1(QCryptographicHash::hash(parts.join('\n').toUtf8(), QCryptographicHash::Sha1).toHex());
}

void QuickPlay::saveCommand(const Instance& inst, const LauncherSettings& s, const Account& acc, const LaunchCommand& cmd)
{
    QJsonArray args;
    for (int i = 0; i < cmd.args.size(); ++i) {
        const bool isToken = i > 0 && cmd.args[i - 1] == QLatin1String("--accessToken");
        args.append(isToken ? kTokenPlaceholder : cmd.args[i]);
    }
    const QJsonObject old = readJsonFile(commandPath(inst));
    QJsonObject o{{"fingerprint", fingerprint(inst, s, acc)},
                  {"program", cmd.program},
                  {"args", args},
                  {"workDir", cmd.workDir},
                  {"startupMs", old.value("startupMs")}};
    writeJsonFile(commandPath(inst), o);
}

bool QuickPlay::loadCommand(const Instance& inst, const LauncherSettings& s, const Account& acc, LaunchCommand& out,
                            qint64* expectedStartupMs)
{
    const QJsonObject o = readJsonFile(commandPath(inst));
    if (expectedStartupMs)
        *expectedStartupMs = qint64(o.value("startupMs").toDouble());
    if (o.value("fingerprint").toString() != fingerprint(inst, s, acc))
        return false;
    out.program = o.value("program").toString();
    out.workDir = o.value("workDir").toString();
    out.args.clear();
    for (const auto& a : o.value("args").toArray())
        out.args << a.toString();
    if (!QFileInfo(out.program).isExecutable() || out.args.isEmpty())
        return false;
    // Everything on the class path must still be there (a quick existence check, no hashing).
    const int cp = int(out.args.indexOf("-cp"));
    if (cp >= 0 && cp + 1 < out.args.size())
        for (const QString& jar : out.args[cp + 1].split(':', Qt::SkipEmptyParts))
            if (!QFileInfo::exists(jar))
                return false;
    return true;
}

void QuickPlay::saveStartupTime(const Instance& inst, qint64 ms)
{
    QJsonObject o = readJsonFile(commandPath(inst));
    if (o.isEmpty())
        return;
    o.insert("startupMs", double(ms));
    writeJsonFile(commandPath(inst), o);
}

// ---------------------------------------------------------------------- AOT cache

namespace {
const QString kMainClassFabric = QStringLiteral("net.fabricmc.loader.impl.launch.knot.KnotClient");

// JVM options are everything before the main class.
int mainClassIndex(const LaunchCommand& cmd)
{
    int i = int(cmd.args.indexOf(kMainClassFabric));
    if (i < 0)
        i = int(cmd.args.indexOf("net.minecraft.client.main.Main"));
    return i;
}

QString aotBase(const Instance& inst, const LaunchCommand& cmd)
{
    const int main = mainClassIndex(cmd);
    QStringList jvm = cmd.args.mid(0, main);
    jvm.prepend(cmd.program);
    const QString key = QString::fromLatin1(
        QCryptographicHash::hash(jvm.join('\n').toUtf8(), QCryptographicHash::Sha1).toHex().left(16));
    return inst.dir + "/.obsidian-aot/" + key;
}
} // namespace

QuickPlay::AotMode QuickPlay::applyAot(const Instance& inst, LaunchCommand& cmd)
{
    if (mainClassIndex(cmd) < 0 || qEnvironmentVariableIsSet("OBSIDIAN_NO_AOT"))
        return AotMode::None;
    const QString base = aotBase(inst, cmd);
    if (QFileInfo(base + ".aot").size() > 0) {
        // If Java can't use the cache (e.g. a different Java), it ignores it and starts normally.
        cmd.args.prepend("-XX:AOTCache=" + base + ".aot");
        return AotMode::Use;
    }
    QDir().mkpath(QFileInfo(base).path());
    cmd.args.prepend("-XX:AOTConfiguration=" + base + ".aotconf");
    cmd.args.prepend("-XX:AOTMode=record");
    return AotMode::Record;
}

bool QuickPlay::buildAotCache(const Instance& inst, const LaunchCommand& cmd)
{
    // `cmd` is the command without our AOT flags.
    const QString base = aotBase(inst, cmd);
    const QString conf = base + ".aotconf";
    if (QFileInfo(conf).size() <= 0) {
        QFile::remove(conf);
        return false;
    }
    QStringList args = {"-XX:AOTMode=create", "-XX:AOTConfiguration=" + conf, "-XX:AOTCache=" + base + ".aot"};
    args += cmd.args.mid(0, mainClassIndex(cmd));
    QProcess p;
    p.setWorkingDirectory(cmd.workDir);
    p.setStandardOutputFile(QProcess::nullDevice());
    p.setStandardErrorFile(QProcess::nullDevice());
    p.start(cmd.program, args);
    const bool ok = p.waitForFinished(10 * 60 * 1000) && p.exitCode() == 0 && QFileInfo(base + ".aot").size() > 0;
    QFile::remove(conf);
    if (!ok) {
        QFile::remove(base + ".aot");
        return false;
    }
    // Drop caches made for older command lines (e.g. before a Fabric update).
    const QDir dir(QFileInfo(base).path());
    for (const QFileInfo& fi : dir.entryInfoList(QDir::Files))
        if (!fi.absoluteFilePath().startsWith(base))
            QFile::remove(fi.absoluteFilePath());
    return true;
}

// ------------------------------------------------------------------ Obsidian Core

bool QuickPlay::ensureObsidianCore(Instance& inst, QString& err)
{
    QFile res(":/mods/obsidian-core.jar");
    if (!res.open(QIODevice::ReadOnly)) {
        err = "The bundled Obsidian Core mod is missing from this build.";
        return false;
    }
    const QByteArray data = res.readAll();
    const QString hash = sha1Hex(data);
    QDir().mkpath(inst.modsDir());
    const QString enabled = inst.modsDir() + "/" + kCoreFile;
    const QString disabled = enabled + ".disabled";
    const QString target = (!QFileInfo::exists(enabled) && QFileInfo::exists(disabled)) ? disabled : enabled;
    if (!(QFileInfo::exists(target) && sha1OfFile(target) == hash)) {
        QSaveFile f(target);
        if (!f.open(QIODevice::WriteOnly) || f.write(data) != data.size() || !f.commit()) {
            err = "Could not write " + target;
            return false;
        }
    }
    inst.mods.insert(kCoreKey, TrackedMod{kCoreFile, hash, true});
    return true;
}

// ----------------------------------------------------------------------- shortcut

bool QuickPlay::createShortcut(const Instance& inst, QString& err, QString* desktopPath)
{
    const QString dataDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    const QString iconPath = dataDir + "/icons/" + inst.id + ".png";
    QDir().mkpath(QFileInfo(iconPath).path());
    const QPixmap icon = inst.managed ? Theme::logo(256) : Art::thumb(Art::forInstance(inst), 256, 48);
    if (!icon.save(iconPath)) {
        err = "Could not save the icon to " + iconPath;
        return false;
    }

    const QString exe = QCoreApplication::applicationFilePath();
    const QString entry = QStringLiteral("[Desktop Entry]\n"
                                         "Type=Application\n"
                                         "Name=%1\n"
                                         "Comment=Play %1 (Obsidian Client)\n"
                                         "Exec=\"%2\" --play %3\n"
                                         "Icon=%4\n"
                                         "Terminal=false\n"
                                         "Categories=Game;\n"
                                         "StartupNotify=false\n")
                              .arg(inst.name, exe, inst.id, iconPath);

    const QString fileName = "obsidian-client-" + inst.id + ".desktop";
    QStringList targets;
    const QString apps = QStandardPaths::writableLocation(QStandardPaths::ApplicationsLocation);
    if (!apps.isEmpty())
        targets << apps + "/" + fileName;
    const QString desktop = QStandardPaths::writableLocation(QStandardPaths::DesktopLocation);
    if (!desktop.isEmpty() && QFileInfo(desktop).isDir() && QDir(desktop) != QDir::home())
        targets << desktop + "/" + fileName;

    for (const QString& path : std::as_const(targets)) {
        QDir().mkpath(QFileInfo(path).path());
        QSaveFile f(path);
        if (!f.open(QIODevice::WriteOnly) || f.write(entry.toUtf8()) < 0 || !f.commit()) {
            err = "Could not write " + path;
            return false;
        }
        QFile::setPermissions(path, QFile::permissions(path) | QFile::ExeOwner | QFile::ExeGroup | QFile::ExeOther);
        if (desktopPath && path.startsWith(desktop))
            *desktopPath = path;
    }
    if (desktopPath && desktopPath->isEmpty() && !targets.isEmpty())
        *desktopPath = targets.first();
    return true;
}

// ---------------------------------------------------------------------------- run

int QuickPlay::run(const QString& instanceId)
{
    LauncherSettings settings;
    settings.load();
    InstanceManager instances;
    instances.setBaseDir(LauncherSettings::instancesDir());
    instances.load();
    if (instanceId == kObsidianInstanceId)
        instances.ensureObsidian();
    const Instance* found = instances.find(instanceId);

    // Show something on screen before doing any work at all.
    auto* window = new LoadingWindow(found ? *found : Instance{});
    window->show();
    QCoreApplication::processEvents();
    trace("loading window shown");

    if (!found) {
        showError(window, "There is no instance called \"" + instanceId + "\". Recreate the shortcut from Obsidian Client.");
        return 1;
    }
    AccountStore accounts;
    accounts.load();
    if (accounts.selected < 0 || accounts.selected >= accounts.accounts.size()) {
        window->hide();
        showError(nullptr, "Open Obsidian Client once and add an account, then this shortcut will start the game directly.");
        return 1;
    }

    Instance inst = *found;
    const Account acc = accounts.accounts[accounts.selected];
    const int accIndex = accounts.selected;
    qint64 expected = 0;
    {
        LaunchCommand probe;
        QuickPlay::loadCommand(inst, settings, acc, probe, &expected);
    }
    window->setExpectedMs(expected > 0 ? expected : 12000);

    auto* proc = new QProcess;
    QElapsedTimer launchClock;
    bool windowShown = false;
    QString failure;

    auto finish = [=, &failure](const QString& error) {
        if (!error.isEmpty()) {
            failure = error;
            window->hide();
            showError(nullptr, error);
            QCoreApplication::exit(1);
        }
    };

    auto startGame = [=, &launchClock, &windowShown](LaunchCommand cmd, Instance prepared, Account used) mutable {
        for (QString& a : cmd.args)
            if (a == kTokenPlaceholder)
                a = used.isMicrosoft() ? used.accessToken : QStringLiteral("0");
        const LaunchCommand plain = cmd;
        const AotMode aot = QuickPlay::applyAot(prepared, cmd);

        if (Instance* cur = instances.find(prepared.id)) {
            Instance updated = *cur;
            updated.loaderVersion = prepared.loaderVersion;
            for (auto it = prepared.mods.begin(); it != prepared.mods.end(); ++it)
                updated.mods.insert(it.key(), it.value());
            updated.lastPlayed = QDateTime::currentSecsSinceEpoch();
            instances.save(updated);
        }

        window->setStatus(aot == AotMode::Record ? QStringLiteral("First start: learning how the game loads (one time only)…")
                                                 : QStringLiteral("Loading Minecraft…"));
        if (aot == AotMode::Record)
            window->setExpectedMs(24000);
        window->setStage(0.08);
        window->restartClock();
        launchClock.start();
        proc->setProgram(cmd.program);
        proc->setArguments(cmd.args);
        proc->setWorkingDirectory(cmd.workDir);
        proc->setProcessChannelMode(QProcess::MergedChannels);

        // Follow the game's log to move the bar, and hide once Minecraft's window exists.
        QObject::connect(proc, &QProcess::readyRead, proc, [=, &windowShown]() mutable {
            const QByteArray chunk = proc->readAll();
            if (windowShown)
                return; // keep draining the pipe so the game never blocks on it
            if (chunk.contains("Loading Minecraft")) {
                window->setStage(0.15);
                window->setStatus("Loading mods…");
            }
            if (chunk.contains("Datafixer") || chunk.contains("Bootstrap")) {
                window->setStage(0.45);
                window->setStatus("Starting Minecraft…");
            }
            if (chunk.contains("Setting user")) {
                trace("minecraft initialised (Setting user)");
                window->setStage(0.85);
                window->setStatus("Opening the game window…");
            }
            if (chunk.contains("Backend library")) {
                trace("minecraft window created");
                windowShown = true;
                window->setStage(1.0);
                if (aot != AotMode::Record)
                    QuickPlay::saveStartupTime(prepared, launchClock.elapsed());
                QTimer::singleShot(350, window, [window] { window->hide(); });
            }
        });
        QObject::connect(proc, &QProcess::finished, proc, [=, &windowShown, &launchClock](int code, QProcess::ExitStatus) {
            const qint64 secs = launchClock.elapsed() / 1000;
            InstanceManager fresh;
            fresh.setBaseDir(LauncherSettings::instancesDir());
            fresh.load();
            if (Instance* cur = fresh.find(prepared.id)) {
                Instance updated = *cur;
                updated.playSeconds += secs;
                fresh.save(updated);
            }
            if (aot == AotMode::Record) { // only builds if the session got far enough to record anything
                // Build the start-up cache now, while nobody is waiting (about 15 s, no window).
                trace("building AOT cache");
                QuickPlay::buildAotCache(prepared, plain);
                trace("AOT cache done");
            }
            if (code != 0 && (!windowShown || secs < 15)) {
                window->hide();
                QString tail = logTail(prepared, 12);
                showError(nullptr, QStringLiteral("Minecraft closed unexpectedly (exit code %1).\n\n%2\n\nFull log: %3")
                                       .arg(code)
                                       .arg(tail.isEmpty() ? QStringLiteral("No log was written.") : tail,
                                            prepared.dir + "/logs/latest.log"));
                QCoreApplication::exit(1);
                return;
            }
            QCoreApplication::exit(0);
        });
        QObject::connect(proc, &QProcess::errorOccurred, proc, [=](QProcess::ProcessError e) {
            if (e == QProcess::FailedToStart) {
                window->hide();
                showError(nullptr, "Java could not be started: " + proc->errorString());
                QCoreApplication::exit(1);
            }
        });
        proc->start();
        trace("java started");
    };

    window->onCancel = [=] {
        if (proc->state() != QProcess::NotRunning) {
            proc->terminate();
            if (!proc->waitForFinished(3000))
                proc->kill();
        }
        QCoreApplication::exit(0);
    };

    // Everything that might touch the network or disk runs off the GUI thread so the
    // loading window keeps animating.
    runInBackground([=]() mutable {
        auto status = [window](const QString& s) { runOnMain([window, s] { window->setStatus(s); }); };
        auto fail = [finish](const QString& e) { runOnMain([finish, e] { finish(e); }); };
        Account a = acc;
        QString err;

        if (a.isMicrosoft() && a.expiresAt < QDateTime::currentSecsSinceEpoch() + 300) {
            status("Signing in…");
            if (!MsAuth::refreshAccount(settings.clientId, a, err))
                return fail("Your Microsoft session could not be refreshed: " + err);
            runOnMain([a, accIndex] {
                AccountStore store;
                store.load();
                if (accIndex >= 0 && accIndex < store.accounts.size() && store.accounts[accIndex].uuid == a.uuid) {
                    store.accounts[accIndex] = a;
                    store.save();
                }
            });
        }
        if (inst.managed && !QuickPlay::ensureObsidianCore(inst, err))
            status(err); // not fatal: the game still runs with the other optimizations

        LaunchCommand cmd;
        if (!QuickPlay::loadCommand(inst, settings, a, cmd)) {
            // First start from this shortcut (or something changed): prepare like the launcher does.
            LaunchRequest req;
            req.rootDir = settings.gameDir;
            req.gameDir = inst.dir;
            req.javaPath = settings.javaPath;
            req.memoryMb = settings.memoryMb;
            req.extraJvmArgs = settings.extraJvmArgs;
            req.account = a;
            req.versionId = inst.mcVersion;
            if (inst.isFabric()) {
                status("Installing Fabric…");
                if (!Fabric::ensureProfile(req.rootDir, inst, false, req.versionId, err))
                    return fail(err);
            }
            bool haveManaged = false;
            for (const auto& t : inst.mods)
                haveManaged = haveManaged || (t.managed && t.file != kCoreFile);
            if (inst.managed && !haveManaged) {
                status("Installing optimizations…");
                if (!Modrinth::syncObsidianMods(inst, [](const QString&) {}, err, nullptr))
                    return fail(err);
            }
            GameInstaller installer(
                req, [](const QString&) {},
                [status](const QString& s, int d, int t) {
                    status(t > 0 ? QStringLiteral("%1 %2%").arg(s).arg(d * 100 / t) : s);
                },
                nullptr);
            if (!installer.prepare(cmd, err))
                return fail(err);
            QuickPlay::saveCommand(inst, settings, a, cmd);
        }
        runOnMain([startGame, cmd, inst, a]() mutable { startGame(cmd, inst, a); });
    });

    const int code = QCoreApplication::exec();
    delete window;
    return failure.isEmpty() ? code : 1;
}
