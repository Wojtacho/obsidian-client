#include "Game.h"
#include "Common.h"
#include "Http.h"
#include "MicrosoftAuth.h"
#include "ModUpdates.h"
#include "Modrinth.h"
#include "Worlds.h"

#include <QApplication>
#include <QCloseEvent>
#include <QCryptographicHash>
#include <QDateTime>
#include <QDesktopServices>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QJsonArray>
#include <QLabel>
#include <QLockFile>
#include <QTimer>
#include <QMessageBox>
#include <QPainter>
#include <QProcess>
#include <QProgressBar>
#include <QPushButton>
#include <QRegularExpression>
#include <QSaveFile>
#include <QStandardPaths>
#include <QSvgRenderer>
#include <QUrl>
#include <QVBoxLayout>
#include <QWidget>
#include <QImage>
#include <QJsonDocument>
#include <atomic>
#include <cstdio>
#include <functional>
#include <zip.h>

namespace {

const QString kCommandFile = QStringLiteral("/.obsidian-launch.json");
const QString kCoreKey = QStringLiteral("obsidian-core");
const QString kCoreFile = QStringLiteral("obsidian-core.jar");
const QString kMainClassFabric = QStringLiteral("net.fabricmc.loader.impl.launch.knot.KnotClient");

// Account values are kept out of the saved command line and filled in at every start.
const QList<QPair<QString, QString>> kAccountArgs = {
    {"--username", "${obsidian_username}"},
    {"--uuid", "${obsidian_uuid}"},
    {"--accessToken", "${obsidian_access_token}"},
    {"--xuid", "${obsidian_xuid}"},
    {"--userType", "${obsidian_user_type}"},
};

// Obsidian Core's Mods tab writes this file to have the game started again after it closes.
const QString kRestartFlag = QStringLiteral("/.obsidian-restart");
const QString kMenuMark = QStringLiteral("/.obsidian/menu-ready"); // Obsidian Core writes it when the menu is usable
const QString kConsoleLog = QStringLiteral("/logs/obsidian-console.log");
const QString kUpdateLock = QStringLiteral("/.obsidian-updating.lock");
const QString kStopUpdate = QStringLiteral("/.obsidian/stop-update");

// OBSIDIAN_TRACE=1 prints timestamps (ms since epoch) of each step, to measure start-up speed.
void trace(const char* what)
{
    static const bool on = qEnvironmentVariableIsSet("OBSIDIAN_TRACE");
    if (on)
        fprintf(stderr, "[trace] %lld %s\n", QDateTime::currentMSecsSinceEpoch(), what);
}

// ------------------------------------------------------------------ saved command

QString commandPath(const Instance& inst)
{
    return inst.dir + kCommandFile;
}

QString fingerprint(const Instance& inst, const LauncherSettings& s)
{
    const QStringList parts = {QCoreApplication::applicationVersion(), QCoreApplication::applicationFilePath(),
                               inst.mcVersion, inst.loader, inst.loaderVersion, s.gameDir, s.javaPath,
                               QString::number(s.memoryMb), s.extraJvmArgs, QStringLiteral("jvm-2")};
    return QString::fromLatin1(QCryptographicHash::hash(parts.join('\n').toUtf8(), QCryptographicHash::Sha1).toHex());
}

void saveCommand(const Instance& inst, const LauncherSettings& s, const LaunchCommand& cmd)
{
    QJsonArray args;
    for (int i = 0; i < cmd.args.size(); ++i) {
        QString a = cmd.args[i];
        if (i > 0)
            for (const auto& [flag, placeholder] : kAccountArgs)
                if (cmd.args[i - 1] == flag)
                    a = placeholder;
        args.append(a);
    }
    writeJsonFile(commandPath(inst), QJsonObject{{"fingerprint", fingerprint(inst, s)},
                                                 {"program", cmd.program},
                                                 {"args", args},
                                                 {"workDir", cmd.workDir}});
}

bool loadCommand(const Instance& inst, const LauncherSettings& s, LaunchCommand& out)
{
    const QJsonObject o = readJsonFile(commandPath(inst));
    if (o.value("fingerprint").toString() != fingerprint(inst, s))
        return false;
    out.program = o.value("program").toString();
    out.workDir = o.value("workDir").toString();
    out.args.clear();
    for (const auto& a : o.value("args").toArray())
        out.args << a.toString();
    if (!QFileInfo(out.program).isExecutable() || out.args.isEmpty())
        return false;
    // Everything on the class path must still be there (existence only, no hashing).
    const int cp = int(out.args.indexOf("-cp"));
    if (cp >= 0 && cp + 1 < out.args.size())
        for (const QString& jar : out.args[cp + 1].split(':', Qt::SkipEmptyParts))
            if (!QFileInfo::exists(jar))
                return false;
    return true;
}

void fillAccount(LaunchCommand& cmd, const Account& a)
{
    const QHash<QString, QString> values = {
        {"${obsidian_username}", a.username},
        {"${obsidian_uuid}", a.uuid},
        {"${obsidian_access_token}", a.isMicrosoft() ? a.accessToken : QStringLiteral("0")},
        {"${obsidian_xuid}", a.isMicrosoft() && !a.xuid.isEmpty() ? a.xuid : QStringLiteral("0")},
        {"${obsidian_user_type}", a.isMicrosoft() ? QStringLiteral("msa") : QStringLiteral("legacy")},
    };
    for (QString& arg : cmd.args)
        if (values.contains(arg))
            arg = values.value(arg);
}

// ---------------------------------------------------------------------- AOT cache
//
// Java 25 AOT cache: the first start records which classes the game loads (that start is
// slower), the cache is built after the game closes, and later starts open the window ~1.2 s sooner.

enum class Aot { None, Use, Record, Pending }; // Pending: recorded, but building it was interrupted

int mainClassIndex(const LaunchCommand& cmd)
{
    int i = int(cmd.args.indexOf(kMainClassFabric));
    if (i < 0)
        i = int(cmd.args.indexOf("net.minecraft.client.main.Main"));
    return i;
}

QString aotBase(const Instance& inst, const LaunchCommand& cmd)
{
    QStringList jvm;
    for (const QString& a : cmd.args.mid(0, mainClassIndex(cmd)))
        if (!a.startsWith("-Dobsidian.")) // our own properties don't change which classes load
            jvm << a;
    jvm.prepend(cmd.program);
    const QByteArray key = QCryptographicHash::hash(jvm.join('\n').toUtf8(), QCryptographicHash::Sha1).toHex().left(16);
    return inst.dir + "/.obsidian-aot/" + QString::fromLatin1(key);
}

Aot applyAot(const Instance& inst, LaunchCommand& cmd)
{
    if (mainClassIndex(cmd) < 0 || qEnvironmentVariableIsSet("OBSIDIAN_NO_AOT"))
        return Aot::None;
    const QString base = aotBase(inst, cmd);
    if (QFileInfo(base + ".aot").size() > 0) {
        // Java ignores an unusable cache. Replaying the recorded method profiles from the cache made
        // Java 25.0.5 crash in its JIT compiler (about 1 start in 20), so only the class data is used.
        cmd.args.prepend("-XX:-AOTReplayTraining");
        cmd.args.prepend("-XX:+UnlockDiagnosticVMOptions");
        cmd.args.prepend("-XX:AOTCache=" + base + ".aot");
        return Aot::Use;
    }
    if (QFileInfo(base + ".aotconf").size() > 0)
        return Aot::Pending; // built after this game closes
    QDir().mkpath(QFileInfo(base).path());
    cmd.args.prepend("-XX:AOTConfiguration=" + base + ".aotconf");
    cmd.args.prepend("-XX:AOTMode=record");
    return Aot::Record;
}

// Blocking (about 15 s). When it is stopped, what was recorded is kept for the next try.
void buildAotCache(const Instance& inst, const LaunchCommand& plain, const std::atomic_bool& stop)
{
    const QString base = aotBase(inst, plain);
    const QString conf = base + ".aotconf";
    if (QFileInfo(conf).size() <= 0) {
        QFile::remove(conf);
        return;
    }
    QStringList args = {"-XX:AOTMode=create", "-XX:AOTConfiguration=" + conf, "-XX:AOTCache=" + base + ".aot"};
    for (const QString& a : plain.args.mid(0, mainClassIndex(plain))) {
        // The cache must be made with the module a Java agent brings (java.instrument), but building it
        // must not run the early-window agent itself.
        args << (a.startsWith("-javaagent:") ? QStringLiteral("--add-modules=java.instrument") : a);
    }
    QProcess p;
    p.setWorkingDirectory(plain.workDir);
    p.setStandardOutputFile(QProcess::nullDevice());
    p.setStandardErrorFile(QProcess::nullDevice());
    p.start(plain.program, args);
    QElapsedTimer clock;
    clock.start();
    while (p.state() != QProcess::NotRunning && !p.waitForFinished(50)) {
        if (!stop && clock.elapsed() < 10 * 60 * 1000)
            continue;
        p.kill();
        p.waitForFinished(5000);
        if (stop) {
            QFile::remove(base + ".aot");
            return;
        }
    }
    const bool ok = p.exitStatus() == QProcess::NormalExit && p.exitCode() == 0
                    && QFileInfo(base + ".aot").size() > 0;
    QFile::remove(conf);
    if (!ok) {
        QFile::remove(base + ".aot");
        return;
    }
    for (const QFileInfo& fi : QDir(QFileInfo(base).path()).entryInfoList(QDir::Files))
        if (!fi.absoluteFilePath().startsWith(base)) // caches for older command lines
            QFile::remove(fi.absoluteFilePath());
}

// ------------------------------------------------------------------ small windows

// Only shown while something is being downloaded.
class DownloadWindow : public QWidget {
public:
    DownloadWindow()
    {
        setWindowTitle("Obsidian Client");
        setWindowIcon(QIcon(Game::logo(64)));
        setFixedSize(420, 180);
        QPalette pal;
        pal.setColor(QPalette::Window, QColor("#0c0a10"));
        pal.setColor(QPalette::WindowText, QColor("#ece8f5"));
        setPalette(pal);
        setAutoFillBackground(true);
        auto* lay = new QVBoxLayout(this);
        lay->setContentsMargins(24, 20, 24, 20);
        auto* title = new QLabel("Installing Minecraft " + kObsidianMcVersion);
        QFont f = title->font();
        f.setPointSizeF(12);
        f.setBold(true);
        title->setFont(f);
        m_stage = new QLabel("Preparing…");
        auto* cancel = new QPushButton("Cancel");
        connect(cancel, &QPushButton::clicked, this, &QWidget::close);
        m_bar = new QProgressBar;
        m_bar->setTextVisible(false);
        m_bar->setFixedHeight(8);
        m_bar->setStyleSheet("QProgressBar{background:#221c2e;border:none;border-radius:4px}"
                             "QProgressBar::chunk{background:#9068ff;border-radius:4px}");
        lay->addWidget(title);
        lay->addWidget(m_stage);
        lay->addWidget(m_bar);
        lay->addWidget(cancel, 0, Qt::AlignRight);
    }
    void progress(const QString& stage, int done, int total)
    {
        m_stage->setText(total > 0 ? QStringLiteral("%1  (%2 / %3)").arg(stage).arg(done).arg(total) : stage);
        m_bar->setRange(0, qMax(0, total));
        m_bar->setValue(done);
    }

    std::function<void()> onCancel;

protected:
    void closeEvent(QCloseEvent* e) override
    {
        if (onCancel)
            onCancel();
        QWidget::closeEvent(e);
    }

private:
    QLabel* m_stage;
    QProgressBar* m_bar;
};

void showError(const QString& text)
{
    QMessageBox::warning(nullptr, "Obsidian Client", text);
}

QString logTail(const Instance& inst, int lines)
{
    QFile f(inst.dir + "/logs/latest.log");
    if (!f.open(QIODevice::ReadOnly))
        return {};
    const QStringList all = QString::fromUtf8(f.readAll()).split('\n');
    return all.mid(qMax(0, int(all.size()) - lines)).join('\n');
}

QString defaultOfflineName()
{
    QString user = qEnvironmentVariable("USER");
    user.remove(QRegularExpression("[^A-Za-z0-9_]"));
    user = user.left(16);
    return Account::isValidName(user) ? user : QStringLiteral("Player");
}

// ------------------------------------------------------------------ early window
//
// Obsidian Core's Java agent opens Minecraft's (Vulkan) window with its loading screen right after Java
// starts; Minecraft later takes that window over. The agent can't decode images or use LWJGL, so the
// logo and icon are prepared here as raw RGBA pixels, from Minecraft's own files on this PC.

QByteArray readZipEntry(const QString& jar, const char* entry)
{
    int err = 0;
    zip_t* z = zip_open(QFile::encodeName(jar).constData(), ZIP_RDONLY, &err);
    if (!z)
        return {};
    QByteArray data;
    zip_stat_t st;
    if (zip_stat(z, entry, 0, &st) == 0) {
        if (zip_file_t* f = zip_fopen(z, entry, 0)) {
            data.resize(qsizetype(st.size));
            if (zip_fread(f, data.data(), st.size) != zip_int64_t(st.size))
                data.clear();
            zip_fclose(f);
        }
    }
    zip_close(z);
    return data;
}

QString argAfter(const QStringList& args, const QString& flag)
{
    const int i = int(args.indexOf(flag));
    return i >= 0 && i + 1 < args.size() ? args[i + 1] : QString();
}

bool writeIfChanged(const QString& path, const QByteArray& data)
{
    QFile f(path);
    if (f.open(QIODevice::ReadOnly) && f.readAll() == data)
        return true;
    f.close();
    QSaveFile out(path);
    return out.open(QIODevice::WriteOnly) && out.write(data) == data.size() && out.commit();
}

void prepareEarlyWindow(LaunchCommand& cmd)
{
    const QString gameDir = cmd.workDir;
    const QString dir = gameDir + "/.obsidian";
    QFile options(gameDir + "/options.txt");
    QString optionsText;
    if (options.open(QIODevice::ReadOnly))
        optionsText = QString::fromUtf8(options.readAll());
    // The agent itself checks for Vulkan, so the command line stays the same for every graphics setting.
    if (qEnvironmentVariableIsSet("OBSIDIAN_NO_EARLY_WINDOW"))
        return;
    const QJsonObject core = readJsonFile(gameDir + "/config/obsidiancore.json");
    if (core.contains("earlyWindow") && !core.value("earlyWindow").toBool())
        return;

    // The exact SDL file Minecraft loads: <extract path>/<LWJGL version>/<arch>/libSDL3.so.
    QString extract;
    for (const QString& a : std::as_const(cmd.args))
        if (a.startsWith("-Dorg.lwjgl.system.SharedLibraryExtractPath="))
            extract = a.section('=', 1);
    QString sdl;
    for (const QFileInfo& v : QDir(extract).entryInfoList(QDir::Dirs | QDir::NoDotAndDotDot))
        if (QFileInfo::exists(v.filePath() + "/x64/libSDL3.so"))
            sdl = v.filePath() + "/x64/libSDL3.so";
    if (sdl.isEmpty())
        return; // first start: Minecraft hasn't unpacked SDL yet

    QString clientJar;
    for (const QString& entry : argAfter(cmd.args, "-cp").split(':'))
        if (QRegularExpression("/versions/[^/]+/[^/]+\\.jar$").match(entry).hasMatch())
            clientJar = entry;
    QImage logo = QImage::fromData(readZipEntry(clientJar, "assets/minecraft/textures/gui/title/mojangstudios.png"));
    if (logo.isNull())
        return;
    const bool dark = optionsText.contains("darkMojangStudiosBackground:true");
    const QColor bg = dark ? QColor(0, 0, 0) : QColor(239, 50, 61);
    QImage logoOnBg(logo.size(), QImage::Format_RGBA8888);
    logoOnBg.fill(bg);
    {
        QPainter p(&logoOnBg);
        p.drawImage(0, 0, logo);
    }

    QDir().mkpath(dir);
    QFile res(":/mods/obsidian-early.jar");
    if (!res.open(QIODevice::ReadOnly) || !writeIfChanged(dir + "/obsidian-early.jar", res.readAll()))
        return;
    if (!writeIfChanged(dir + "/logo.rgba", QByteArray(reinterpret_cast<const char*>(logoOnBg.constBits()), logoOnBg.sizeInBytes())))
        return;

    // Minecraft's 256 px window icon from the asset store.
    QString iconLine;
    const QString assets = argAfter(cmd.args, "--assetsDir");
    const QJsonObject index = readJsonFile(assets + "/indexes/" + argAfter(cmd.args, "--assetIndex") + ".json");
    const QString hash = index.value("objects").toObject().value("icons/icon_256x256.png").toObject().value("hash").toString();
    QImage icon(assets + "/objects/" + hash.left(2) + "/" + hash);
    if (!hash.isEmpty() && !icon.isNull()) {
        icon = icon.convertToFormat(QImage::Format_RGBA8888);
        if (writeIfChanged(dir + "/icon.rgba", QByteArray(reinterpret_cast<const char*>(icon.constBits()), icon.sizeInBytes())))
            iconLine = QStringLiteral("icon=%1/icon.rgba\niconWidth=%2\niconHeight=%3\n").arg(dir).arg(icon.width()).arg(icon.height());
    }

    const QString version = argAfter(cmd.args, "--version").section('-', -1); // fabric-loader-x-26.3 -> 26.3
    const QJsonObject coreCfg = core;
    const bool brand = !coreCfg.contains("brandWindowTitle") || coreCfg.value("brandWindowTitle").toBool();
    const QString props = "options=" + gameDir + "/options.txt\n"
                          + QStringLiteral("sdl=%1\nversion=%2\ntitle=%3\nlogo=%4/logo.rgba\nlogoWidth=%5\nlogoHeight=%6\n"
                                         "bgR=%7\nbgG=%8\nbgB=%9\n")
                              .arg(sdl, version, (brand ? "Obsidian Client " : "Minecraft* ") + version, dir)
                              .arg(logoOnBg.width())
                              .arg(logoOnBg.height())
                              .arg(bg.red())
                              .arg(bg.green())
                              .arg(bg.blue())
                          + iconLine;
    if (!writeIfChanged(dir + "/early.properties", props.toUtf8()))
        return;
    cmd.args.prepend("-javaagent:" + dir + "/obsidian-early.jar=" + dir + "/early.properties");
}

// ------------------------------------------------------------------------ runner

class Runner : public QObject {
public:
    int exec(bool repair)
    {
        m_settings.load();
        m_inst = Game::obsidianInstance();

        // Clicking the app while the game is already running does nothing.
        m_gameLock = std::make_unique<QLockFile>(m_inst.dir + "/.obsidian-running.lock");
        m_gameLock->setStaleLockTime(0);
        if (!m_gameLock->tryLock(0))
            return 0;

        QDir().mkpath(m_inst.dir + "/.obsidian");
        if (repair)
            askForRepair();
        QTimer::singleShot(0, this, [this] { startWhenFree(); });
        return QCoreApplication::exec();
    }

private:
    void askForRepair() const
    {
        QFile f(Game::repairRequestFile(m_inst));
        if (!f.open(QIODevice::WriteOnly))
            fprintf(stderr, "Could not write %s\n", qPrintable(f.fileName()));
    }

    void start()
    {
        trace("start");
        m_cancelled = false;
        QFile::remove(tokenFile()); // from a start that was cut off
        AccountStore accounts;
        accounts.load();
        if (accounts.selected < 0 || accounts.selected >= accounts.accounts.size()) {
            // First start: play offline under the system user name; it can be changed in the main menu.
            accounts.accounts << Account::makeOffline(defaultOfflineName());
            accounts.selected = int(accounts.accounts.size()) - 1;
            accounts.save();
        }
        const Account acc = accounts.accounts[accounts.selected];
        const int accIndex = accounts.selected;
        const Instance inst = m_inst;
        const LauncherSettings settings = m_settings;

        runInBackground([this, acc, accIndex, inst, settings]() mutable {
            Account a = acc;
            Instance i = inst;
            QString err;
            // An update that was cut off, or that the player wants undone.
            const bool undoAsked = QFile::remove(ModUpdates::undoRequestFile(i));
            if (ModUpdates::interrupted(i) || undoAsked) {
                QStringList back;
                QString e;
                if (!ModUpdates::undo(i, back, e))
                    fprintf(stderr, "Undoing the update: %s\n", qPrintable(e));
            }
            QString accountError;
            bool signIn = false;
            if (a.isMicrosoft() && a.expiresAt < QDateTime::currentSecsSinceEpoch() + 300) {
                if (MsAuth::refreshAccount(settings.clientId, a, err, &signIn)) {
                    AccountStore store;
                    store.load();
                    if (accIndex < store.accounts.size() && store.accounts[accIndex].uuid == a.uuid) {
                        store.accounts[accIndex] = a;
                        store.save();
                    }
                } else {
                    fprintf(stderr, "Microsoft session refresh failed: %s\n", qPrintable(err));
                    if (a.expiresAt < QDateTime::currentSecsSinceEpoch() + 60)
                        accountError = err;
                    err.clear();
                }
            }
            if (!Game::ensureObsidianCore(i, err))
                fprintf(stderr, "Obsidian Core: %s\n", qPrintable(err));

            LaunchCommand cmd;
            const bool repair = QFile::remove(Game::repairRequestFile(i));
            bool ready = loadCommand(i, settings, cmd);
            QString repairError;
            if (!ready || repair) {
                const int before = Downloader::fetched();
                LaunchCommand fresh;
                ready = prepare(i, settings, a, repair, fresh, err);
                if (ready)
                    cmd = fresh;
                if (repair) {
                    writeJsonFile(i.dir + "/.obsidian/repair-status.json",
                                  {{"time", double(QDateTime::currentSecsSinceEpoch())},
                                   {"files", Downloader::fetched() - before},
                                   {"error", err}});
                    if (!ready && !m_cancelled && !err.isEmpty() && loadCommand(i, settings, cmd)) {
                        repairError = err; // offline, perhaps: what is there can still be played
                        ready = true;
                    }
                }
                if (!ready)
                    return fail(err);
            }
            runOnMain([this, cmd, a, i, accountError, signIn, repairError] {
                if (!repairError.isEmpty() && !m_cancelled)
                    showError("The repair could not be finished:\n\n" + repairError);
                launch(cmd, a, i, accountError, signIn);
            });
        });
    }

    // Downloads what is missing (repair: also what is damaged) and makes the command line. Off the GUI thread.
    bool prepare(Instance& i, const LauncherSettings& settings, const Account& a, bool repair, LaunchCommand& cmd, QString& err)
    {
        LaunchRequest req;
        req.rootDir = settings.gameDir;
        req.gameDir = i.dir;
        req.javaPath = settings.javaPath;
        req.memoryMb = settings.memoryMb;
        req.extraJvmArgs = settings.extraJvmArgs;
        req.account = a;
        req.versionId = i.mcVersion;
        req.verify = repair;
        auto progress = [this](const QString& s, int d, int t) {
            runOnMain([this, s, d, t] { showProgress(s, d, t); });
        };
        progress("Installing Fabric", 0, 0);
        if (!Fabric::ensureProfile(req.rootDir, i, false, req.versionId, err))
            return false;
        bool haveSet = false;
        for (const auto& t : std::as_const(i.mods))
            haveSet = haveSet || (t.managed && t.file != kCoreFile);
        if (!haveSet) {
            progress("Installing optimization mods", 0, 0);
            if (!Modrinth::syncObsidianMods(i, [](const QString&) {}, err, &m_cancelled))
                return false;
        }
        GameInstaller installer(req, [](const QString&) {}, progress, &m_cancelled);
        if (!installer.prepare(cmd, err))
            return false;
        saveCommand(i, settings, cmd);
        if (repair) { // made from the files; made again by the next starts
            QDir(i.dir + "/.obsidian/class-cache").removeRecursively();
            QDir(i.dir + "/.obsidian-aot").removeRecursively();
            return Modrinth::repair(i, [&](int d, int t) { progress("Checking mods", d, t); }, err, &m_cancelled);
        }
        return true;
    }

    QString tokenFile() const { return m_inst.dir + "/.obsidian/start.args"; }

    // The game's arguments contain the account's token, and every program can read a command line. Java reads
    // them from a file that only this user can open, and that is deleted right after.
    bool hideGameArgs(LaunchCommand& cmd, QString& err)
    {
        const int main = mainClassIndex(cmd);
        if (main < 0)
            return true;
        QSaveFile f(tokenFile());
        const QByteArray data = Game::javaArgFile(cmd.args.mid(main));
        if (!f.open(QIODevice::WriteOnly) || !f.setPermissions(QFile::ReadOwner | QFile::WriteOwner)
            || f.write(data) != data.size() || !f.commit()) {
            err = "Could not write " + tokenFile();
            return false;
        }
        cmd.args = cmd.args.mid(0, main) << "@" + tokenFile();
        return true;
    }

    void showProgress(const QString& stage, int done, int total)
    {
        // Only real downloads get a window; quick checks stay invisible.
        if (m_cancelled)
            return;
        if (!m_window && total > 0 && done < total) {
            m_window = new DownloadWindow;
            m_window->onCancel = [this] {
                m_cancelled = true;
                Http::cancelAll();
            };
            m_window->show();
        }
        if (m_window)
            m_window->progress(stage, done, total);
    }

    void fail(const QString& err)
    {
        runOnMain([this, err] {
            delete m_window;
            m_window = nullptr;
            if (m_cancelled) {
                QCoreApplication::exit(0);
                return;
            }
            showError("Minecraft could not be started:\n\n" + err);
            QCoreApplication::exit(1);
        });
    }

    void launch(LaunchCommand cmd, const Account& acc, Instance prepared, const QString& accountError, bool signIn)
    {
        delete m_window;
        m_window = nullptr;
        if (m_cancelled) { // in the last moment
            QCoreApplication::exit(0);
            return;
        }

        // Save mods/loader changes made while preparing.
        InstanceManager mgr;
        mgr.setBaseDir(LauncherSettings::instancesDir());
        mgr.load();
        if (Instance* cur = mgr.find(prepared.id)) {
            Instance updated = *cur;
            updated.loaderVersion = prepared.loaderVersion;
            for (auto it = prepared.mods.begin(); it != prepared.mods.end(); ++it)
                updated.mods.insert(it.key(), it.value());
            updated.lastPlayed = QDateTime::currentSecsSinceEpoch();
            mgr.save(updated);
            m_inst = updated;
        }

        fillAccount(cmd, acc);
        prepareEarlyWindow(cmd);
        // Tell Obsidian Core how to reach us for the account menu.
        cmd.args.prepend("-Dobsidian.instanceDir=" + m_inst.dir);
        cmd.args.prepend("-Dobsidian.app=" + QCoreApplication::applicationFilePath());
        if (!accountError.isEmpty()) { // shown in the main menu
            cmd.args.prepend("-Dobsidian.accountError=" + accountError.simplified().left(200));
            cmd.args.prepend(QStringLiteral("-Dobsidian.accountSignIn=") + (signIn ? "true" : "false"));
        }
        m_plain = cmd;
        m_aot = applyAot(m_inst, cmd);
        QFile::remove(m_inst.dir + kRestartFlag);
        QString argError;
        if (!hideGameArgs(cmd, argError)) {
            showError("Minecraft could not be started:\n\n" + argError);
            QCoreApplication::exit(1);
            return;
        }

        m_proc = new QProcess(this);
        m_proc->setProgram(cmd.program);
        m_proc->setArguments(cmd.args);
        m_proc->setWorkingDirectory(cmd.workDir);
        // The game writes logs/latest.log itself. Its error output is kept: Java's and Fabric's own errors go there.
        m_proc->setStandardOutputFile(QProcess::nullDevice());
        QDir().mkpath(m_inst.dir + "/logs");
        m_proc->setStandardErrorFile(m_inst.dir + kConsoleLog);
        QFile::remove(m_inst.dir + kMenuMark);
        m_launchJars = jarsIn(m_inst);
        m_started = QDateTime::currentDateTime().addSecs(-1);
        connect(m_proc, &QProcess::finished, this, [this](int code, QProcess::ExitStatus status) { finished(code, status); });
        connect(m_proc, &QProcess::errorOccurred, this, [this](QProcess::ProcessError e) {
            if (e == QProcess::FailedToStart) {
                QFile::remove(tokenFile());
                showError("Java could not be started: " + m_proc->errorString());
                QCoreApplication::exit(1);
            }
        });
        m_clock.start();
        m_proc->start();
        trace("java started");
        // Java reads it in its first milliseconds; the wait is for a computer that is very busy.
        QTimer::singleShot(10000, m_proc, [this] { QFile::remove(tokenFile()); });
    }

    // Minecraft reached its menu (Obsidian Core leaves a mark).
    bool reachedMenu(qint64 secs) const
    {
        if (!QFileInfo::exists(m_inst.modsDir() + "/" + kCoreFile)) // turned off by the player: no mark to go by
            return secs >= 60;
        return QFileInfo::exists(m_inst.dir + kMenuMark);
    }

    static QStringList jarsIn(const Instance& inst)
    {
        return QDir(inst.modsDir()).entryList({"*.jar"}, QDir::Files, QDir::Name);
    }

    QString lastGoodFile() const { return m_inst.dir + "/.obsidian/last-good.json"; }

    void finished(int code, QProcess::ExitStatus status)
    {
        const qint64 secs = m_clock.elapsed() / 1000;
        m_proc->deleteLater();
        m_proc = nullptr;
        QFile::remove(tokenFile());

        InstanceManager mgr;
        mgr.setBaseDir(LauncherSettings::instancesDir());
        mgr.load();
        if (Instance* cur = mgr.find(m_inst.id)) {
            Instance updated = *cur;
            updated.playSeconds += secs;
            mgr.save(updated);
            m_inst = updated; // mods may have been changed in the Mods tab
        }

        const bool ready = reachedMenu(secs);
        if (ready) {
            ModUpdates::confirm(m_inst);
            writeJsonFile(lastGoodFile(), {{"jars", QJsonArray::fromStringList(m_launchJars)}});
        }
        if (QFile::remove(m_inst.dir + kRestartFlag)) { // new mods or settings need a restart
            m_settings.load();
            start();
            return;
        }
        // 130/143 (or SIGINT/SIGTERM): the game was told to close (Ctrl+C, shutdown, logout), not a crash.
        const bool askedToClose = status == QProcess::CrashExit ? code == 2 || code == 15 : code == 130 || code == 143;
        const bool crashed = (code != 0 || status == QProcess::CrashExit) && !askedToClose;
        if (crashed && (ready ? crashDialog(code, status, false) : startFailed(code, status))) {
            m_settings.load();
            start();
            return;
        }
        update();
    }

    // Minecraft never got to its menu: undo an update, or turn off what was added. True: start again.
    bool startFailed(int code, QProcess::ExitStatus status)
    {
        if (ModUpdates::untested(m_inst)) {
            QStringList back;
            QString err;
            if (ModUpdates::undo(m_inst, back, err) || !back.isEmpty())
                return ask("Minecraft did not start after an update, so the update was undone.",
                           "Back to:\n" + back.join('\n') + (err.isEmpty() ? QString() : "\n\n" + err)
                               + "\n\nThese versions won't be installed again; newer ones will.");
        }
        const QJsonObject good = readJsonFile(lastGoodFile());
        QStringList added;
        if (!good.isEmpty())
            for (const QString& jar : std::as_const(m_launchJars)) {
                bool managed = jar == kCoreFile;
                for (const auto& t : std::as_const(m_inst.mods))
                    managed = managed || (t.managed && t.file == jar);
                if (!managed && !good["jars"].toArray().contains(jar))
                    added << jar;
            }
        if (!added.isEmpty()) {
            QMessageBox box(QMessageBox::Warning, "Obsidian Client", "Minecraft did not start with the newly added mods.");
            box.setInformativeText(added.join('\n') + "\n\n" + crashReason(code, status));
            auto* off = box.addButton("Turn them off and start", QMessageBox::AcceptRole);
            auto* again = box.addButton("Start again", QMessageBox::ActionRole);
            box.addButton(QMessageBox::Close);
            box.exec();
            if (box.clickedButton() == off)
                for (const QString& jar : std::as_const(added)) {
                    const QString p = m_inst.modsDir() + "/" + jar;
                    QFile::remove(p + ".disabled");
                    QFile::rename(p, p + ".disabled");
                }
            return box.clickedButton() == off || box.clickedButton() == again;
        }
        return crashDialog(code, status, true);
    }

    static bool ask(const QString& text, const QString& more)
    {
        QMessageBox box(QMessageBox::Warning, "Obsidian Client", text);
        box.setInformativeText(more);
        auto* again = box.addButton("Start again", QMessageBox::AcceptRole);
        box.addButton(QMessageBox::Close);
        box.exec();
        return box.clickedButton() == again;
    }

    // The newest file in dir that was written while this game ran.
    QString newest(const QString& dir, const QString& pattern) const
    {
        const QFileInfoList l = QDir(dir).entryInfoList({pattern}, QDir::Files, QDir::Time);
        return !l.isEmpty() && l.first().lastModified() >= m_started ? l.first().filePath() : QString();
    }

    QString crashFile() const
    {
        QString f = newest(m_inst.dir + "/crash-reports", "*.txt");
        if (f.isEmpty())
            f = newest(m_inst.dir, "hs_err_pid*.log");
        return f;
    }

    // One or two lines that say what happened.
    QString crashReason(int code, QProcess::ExitStatus status) const
    {
        if (status == QProcess::CrashExit && code == 9)
            return "The system stopped Minecraft, perhaps because the computer ran out of memory.";
        QFile f(crashFile());
        if (f.fileName().contains("/crash-reports/") && f.open(QIODevice::ReadOnly)) {
            const QStringList lines = QString::fromUtf8(f.read(64 * 1024)).split('\n');
            for (int i = 0; i < lines.size(); ++i)
                if (lines[i].startsWith("Description: ")) {
                    QString r = lines[i].mid(13);
                    for (int j = i + 1; j < lines.size(); ++j)
                        if (!lines[j].trimmed().isEmpty())
                            return r + "\n" + lines[j].trimmed().left(300);
                    return r;
                }
        }
        f.close();
        if (f.fileName().contains("hs_err_pid"))
            return "Java itself crashed (often a graphics driver or a native library).";
        // Java's and Fabric's own errors, from before Minecraft writes a log.
        QFile con(m_inst.dir + kConsoleLog);
        if (con.open(QIODevice::ReadOnly)) {
            const QString text = QString::fromUtf8(con.readAll()).trimmed();
            static const QRegularExpression problem("Exception|Error|error:|Could not");
            if (text.contains(problem))
                return text.right(900);
        }
        return logTail(m_inst, 12);
    }

    bool crashDialog(int code, QProcess::ExitStatus status, bool offerRepair)
    {
        QMessageBox box(QMessageBox::Warning, "Obsidian Client", "Minecraft crashed.");
        const QString report = crashFile();
        const QString file = report.isEmpty() ? m_inst.dir + "/logs/latest.log" : report;
        box.setInformativeText(crashReason(code, status) + "\n\n"
                               + (status == QProcess::CrashExit ? QStringLiteral("Signal %1").arg(code)
                                                                : QStringLiteral("Exit code %1").arg(code))
                               + "\n" + file);
        auto* again = box.addButton("Start again", QMessageBox::AcceptRole);
        auto* open = box.addButton(report.isEmpty() ? "Open log" : "Open report", QMessageBox::ActionRole);
        auto* repair = offerRepair ? box.addButton("Repair and start", QMessageBox::ActionRole) : nullptr;
        box.addButton(QMessageBox::Close);
        for (;;) {
            box.exec();
            if (box.clickedButton() != open)
                break;
            QDesktopServices::openUrl(QUrl::fromLocalFile(file));
        }
        if (repair && box.clickedButton() == repair) {
            askForRepair();
            return true;
        }
        return box.clickedButton() == again;
    }

    // What piles up: unpacked live mods (only used while the game runs) and old crash reports.
    static void cleanUp(const Instance& inst)
    {
        QDir(inst.dir + "/.obsidian/live-mods").removeRecursively();
        Game::removeOldReports(inst.dir + "/crash-reports", "crash-*.txt");
        Game::removeOldReports(inst.dir, "hs_err_pid*.log");
    }

    // Back up worlds and check for Fabric and mod updates now, while nobody is waiting; they apply next start.
    // The update lock is taken before the game lock is given up, so a game that is started meanwhile waits for it,
    // and asks for it to stop.
    void update()
    {
        m_updateLock = std::make_unique<QLockFile>(m_inst.dir + kUpdateLock);
        m_updateLock->setStaleLockTime(0);
        if (!m_updateLock->tryLock(0)) {
            QCoreApplication::exit(0);
            return;
        }
        QFile::remove(m_inst.dir + kStopUpdate);
        m_gameLock->unlock();
        auto* watch = new QTimer(this);
        connect(watch, &QTimer::timeout, this, [this] {
            if (QFileInfo::exists(m_inst.dir + kStopUpdate)) {
                m_stop = true;
                Http::cancelAll();
            }
        });
        watch->start(50);
        m_settings.load(); // may have been changed in the game
        Instance inst = m_inst;
        const LauncherSettings settings = m_settings;
        const LaunchCommand plain = m_plain;
        const bool buildAot = m_aot == Aot::Record || m_aot == Aot::Pending;
        runInBackground([this, inst, settings, plain, buildAot]() mutable {
            QString err;
            cleanUp(inst);
            if (buildAot && !m_stop)
                buildAotCache(inst, plain, m_stop);
            Worlds::backUp(inst, settings.worldBackups, false, err, &m_stop);
            if (settings.autoUpdate && !m_stop) {
                QString e;
                if (!ModUpdates::run(inst, settings, e, &m_stop) && !e.isEmpty())
                    err = e;
            }
            if (!err.isEmpty())
                fprintf(stderr, "Update: %s\n", qPrintable(err));
            writeJsonFile(inst.dir + "/.obsidian/update-status.json", {{"error", m_stop ? QString() : err}});
            runOnMain([this] {
                m_updateLock->unlock();
                QCoreApplication::exit(0);
            });
        });
    }

    // An update from the last session may still be running: have it stop, then start.
    void startWhenFree()
    {
        auto lock = std::make_shared<QLockFile>(m_inst.dir + kUpdateLock);
        lock->setStaleLockTime(0);
        if (lock->tryLock(0)) {
            lock->unlock();
            QFile::remove(m_inst.dir + kStopUpdate);
            start();
            return;
        }
        QFile f(m_inst.dir + kStopUpdate);
        if (f.open(QIODevice::WriteOnly))
            f.close();
        QTimer::singleShot(50, this, [this] { startWhenFree(); });
    }

    LauncherSettings m_settings;
    Instance m_inst;
    std::unique_ptr<QLockFile> m_gameLock;
    DownloadWindow* m_window = nullptr;
    QProcess* m_proc = nullptr;
    LaunchCommand m_plain;
    Aot m_aot = Aot::None;
    QElapsedTimer m_clock;
    QDateTime m_started;
    QStringList m_launchJars;
    std::unique_ptr<QLockFile> m_updateLock;
    std::atomic_bool m_stop{false};
    std::atomic_bool m_cancelled{false}; // the player closed the download window
};

} // namespace

// ------------------------------------------------------------------------- public

int Game::run(bool repair)
{
    Runner r;
    return r.exec(repair);
}

QString Game::repairRequestFile(const Instance& inst)
{
    return inst.dir + "/.obsidian/repair-request";
}

QByteArray Game::javaArgFile(const QStringList& args)
{
    QByteArray out;
    for (QString a : args) {
        a.replace('\\', "\\\\").replace('"', "\\\"").replace('\n', "\\n").replace('\r', "\\r");
        out += '"' + a.toUtf8() + "\"\n";
    }
    return out;
}

void Game::removeOldReports(const QString& dir, const QString& pattern)
{
    const QFileInfoList l = QDir(dir).entryInfoList({pattern}, QDir::Files, QDir::Time); // newest first
    for (int i = 10; i < l.size(); ++i)
        if (l[i].lastModified().daysTo(QDateTime::currentDateTime()) > 30)
            QFile::remove(l[i].filePath());
}

Instance Game::obsidianInstance()
{
    InstanceManager mgr;
    mgr.setBaseDir(LauncherSettings::instancesDir());
    mgr.load();
    mgr.ensureObsidian();
    return *mgr.find(kObsidianInstanceId);
}

// Mods that used to be part of the optimization set (Modrinth project ids). Removed from existing
// installs at the next start; a copy the user installed themselves is kept.
static const QStringList kRetiredMods = {QStringLiteral("LQ3K71Q1")}; // Dynamic FPS

static void removeRetiredMods(Instance& inst)
{
    bool changed = false;
    for (const QString& id : kRetiredMods) {
        const TrackedMod t = inst.mods.value(id);
        if (!t.managed || t.file.isEmpty())
            continue;
        QFile::remove(inst.modsDir() + "/" + t.file);
        QFile::remove(inst.modsDir() + "/" + t.file + ".disabled");
        inst.mods.remove(id);
        changed = true;
    }
    if (!changed)
        return;
    InstanceManager mgr;
    mgr.setBaseDir(LauncherSettings::instancesDir());
    mgr.load();
    if (Instance* cur = mgr.find(inst.id)) {
        Instance updated = *cur;
        updated.mods = inst.mods;
        mgr.save(updated);
    }
}

static int physicalCores()
{
    QFile f("/proc/cpuinfo");
    if (f.open(QIODevice::ReadOnly))
        for (const QByteArray& line : f.readAll().split('\n'))
            if (line.startsWith("cpu cores"))
                return line.mid(line.indexOf(':') + 1).trimmed().toInt();
    return 0;
}

// Terrain threads on half of the processor's cores: measured as the best balance between smoothness and
// how fast terrain appears. Only replaces the mods' own defaults, never a value the user chose.
static void tunePerformance(const Instance& inst)
{
    const int threads = physicalCores() / 2;
    if (threads < 2)
        return;
    const QString config = inst.dir + "/config";
    QDir().mkpath(config);
    const QString c2me = config + "/c2me.toml";
    const QByteArray key = "defaultGlobalExecutorParallelismExpression = ", value = '"' + QByteArray::number(threads) + '"';
    QFile f(c2me);
    if (!f.exists()) {
        if (f.open(QIODevice::WriteOnly))
            f.write("version = 3\n" + key + value + "\n");
    } else if (f.open(QIODevice::ReadOnly)) {
        QByteArray text = f.readAll();
        f.close();
        if (text.contains(key + "\"default\"")) {
            text.replace(key + "\"default\"", key + value);
            writeIfChanged(c2me, text);
        }
    }
    // Sodium: 0 means automatic. Set once, so choosing automatic again in its menu sticks.
    const QString marker = inst.dir + "/.obsidian/tuned-sodium";
    QFile s(config + "/sodium-options.json");
    if (QFileInfo::exists(marker) || !s.open(QIODevice::ReadOnly))
        return;
    QJsonObject o = QJsonDocument::fromJson(s.readAll()).object();
    s.close();
    QJsonObject p = o["performance"].toObject();
    if (p.contains("chunk_builder_threads") && p["chunk_builder_threads"].toInt() == 0) {
        p["chunk_builder_threads"] = threads;
        o["performance"] = p;
        writeIfChanged(s.fileName(), QJsonDocument(o).toJson());
    }
    QDir().mkpath(inst.dir + "/.obsidian");
    QFile m(marker);
    if (m.open(QIODevice::WriteOnly))
        m.write("1\n");
}

bool Game::ensureObsidianCore(Instance& inst, QString& err)
{
    removeRetiredMods(inst);
    tunePerformance(inst);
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
    TrackedMod core;
    core.file = kCoreFile;
    core.versionId = hash;
    core.managed = true;
    inst.mods.insert(kCoreKey, core);
    return true;
}

bool Game::installShortcut(QString& err, QString* desktopPath)
{
    const QString dataDir = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    const QString iconPath = dataDir + "/icons/obsidian-client.png";
    QDir().mkpath(QFileInfo(iconPath).path());
    if (!logo(256).save(iconPath)) {
        err = "Could not save the icon to " + iconPath;
        return false;
    }
    const QString entry = QStringLiteral("[Desktop Entry]\n"
                                         "Type=Application\n"
                                         "Name=Obsidian Client\n"
                                         "Comment=Minecraft %1 with performance mods\n"
                                         "Exec=\"%2\"\n"
                                         "Icon=%3\n"
                                         "Terminal=false\n"
                                         "Categories=Game;\n"
                                         "StartupNotify=false\n")
                              .arg(kObsidianMcVersion, QCoreApplication::applicationFilePath(), iconPath);

    const QString apps = QStandardPaths::writableLocation(QStandardPaths::ApplicationsLocation);
    const QString desktop = QStandardPaths::writableLocation(QStandardPaths::DesktopLocation);
    QStringList dirs;
    if (!apps.isEmpty())
        dirs << apps;
    if (!desktop.isEmpty() && QFileInfo(desktop).isDir() && QDir(desktop) != QDir::home())
        dirs << desktop;
    for (const QString& dir : std::as_const(dirs)) {
        QFile::remove(dir + "/obsidian-client-obsidian.desktop"); // shortcut from the old launcher
        const QString path = dir + "/obsidian-client.desktop";
        QDir().mkpath(dir);
        QSaveFile f(path);
        if (!f.open(QIODevice::WriteOnly) || f.write(entry.toUtf8()) < 0 || !f.commit()) {
            err = "Could not write " + path;
            return false;
        }
        QFile::setPermissions(path, QFile::permissions(path) | QFile::ExeOwner | QFile::ExeGroup | QFile::ExeOther);
        if (desktopPath)
            *desktopPath = path;
    }
    return true;
}

QPixmap Game::logo(int px)
{
    static const QByteArray svg = R"svg(<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">
<defs>
 <linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#d4b8ff"/><stop offset="1" stop-color="#6a35e8"/></linearGradient>
 <linearGradient id="d" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2a1d45"/><stop offset="1" stop-color="#120d1d"/></linearGradient>
</defs>
<path d="M32 3 L56 17 L56 47 L32 61 L8 47 L8 17 Z" fill="url(#d)" stroke="url(#g)" stroke-width="3" stroke-linejoin="round"/>
<path d="M32 13 L45 21 L41 43 L32 51 L23 43 L19 21 Z" fill="url(#g)"/>
<path d="M19 21 L32 29 L45 21 M32 29 L32 51" fill="none" stroke="#1a1229" stroke-width="2" stroke-opacity="0.55" stroke-linejoin="round"/>
<path d="M32 13 L38 17 L32 21 L26 17 Z" fill="#ffffff" fill-opacity="0.35"/>
</svg>)svg";
    QPixmap pm(px, px);
    pm.fill(Qt::transparent);
    QSvgRenderer r(svg);
    QPainter p(&pm);
    p.setRenderHint(QPainter::Antialiasing);
    r.render(&p);
    return pm;
}
