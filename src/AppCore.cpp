#include "AppCore.h"
#include "QuickPlay.h"
#include "Common.h"
#include "GameSession.h"
#include "MicrosoftAuth.h"

#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <memory>

AppCore::AppCore(QObject* parent) : QObject(parent)
{
    settings.load();
    accounts.load();
    instances.setBaseDir(LauncherSettings::instancesDir());
    instances.load();
    instances.ensureObsidian();
    loadRemoteData();
}

AppCore::~AppCore()
{
    m_cancel = true;
}

void AppCore::loadRemoteData()
{
    runInBackground([this] {
        QString err;
        const QList<VersionEntry> list = GameInstaller::fetchManifest(err);
        const QStringList fabric = Fabric::gameVersions(false, err);
        runOnMain([this, list, fabric] {
            versions = list;
            fabricVersions = QSet<QString>(fabric.begin(), fabric.end());
            emit versionsLoaded();
        });
    });
    runInBackground([this] {
        QStringList slugs;
        for (const auto& m : obsidianMods())
            slugs << m.slug;
        QList<Modrinth::Project> list;
        QString err;
        if (!Modrinth::projects(slugs, list, err))
            return;
        runOnMain([this, list] {
            for (const auto& p : list)
                obsidianModInfo.insert(p.slug, p);
            emit obsidianInfoLoaded();
        });
    });
}

const Account* AppCore::currentAccount() const
{
    if (accounts.selected < 0 || accounts.selected >= accounts.accounts.size())
        return nullptr;
    return &accounts.accounts[accounts.selected];
}

void AppCore::saveAccounts()
{
    accounts.save();
    emit accountsChanged();
}

// ------------------------------------------------------------------ instances

QString AppCore::createInstance(const QString& name, const QString& mcVersion, const QString& loader)
{
    const Instance inst = instances.create(name, mcVersion, loader);
    emit instancesChanged();
    return inst.id;
}

bool AppCore::deleteInstance(const QString& id, QString& err)
{
    if (isRunning(id) || isPreparing(id)) {
        err = "Stop the game first.";
        return false;
    }
    if (!instances.remove(id, err))
        return false;
    delete m_sessions.take(id);
    emit instancesChanged();
    return true;
}

void AppCore::renameInstance(const QString& id, const QString& name)
{
    if (Instance* i = instance(id)) {
        i->name = name;
        instances.save(*i);
        emit instancesChanged();
    }
}

// ----------------------------------------------------------------------- mods

bool AppCore::isInstalling(const QString& instanceId, const QString& projectId) const
{
    return m_installing.contains(instanceId + "|" + projectId);
}

bool AppCore::hasProject(const QString& instanceId, const QString& projectId)
{
    Instance* inst = instance(instanceId);
    if (!inst || !inst->mods.contains(projectId))
        return false;
    const QString f = inst->modsDir() + "/" + inst->mods.value(projectId).file;
    return QFileInfo::exists(f) || QFileInfo::exists(f + ".disabled");
}

void AppCore::installMod(const QString& instanceId, const Modrinth::Project& project)
{
    Instance* inst = instance(instanceId);
    if (!inst)
        return;
    const QString key = instanceId + "|" + project.id;
    if (m_installing.contains(key))
        return;
    m_installing.insert(key);
    emit modsChanged(instanceId);

    Instance copy = *inst;
    runInBackground([this, copy, project, key, instanceId]() mutable {
        QString err;
        const bool ok = Modrinth::install(copy, project.id, false, {}, err);
        runOnMain([this, copy, ok, err, key, instanceId, project] {
            m_installing.remove(key);
            if (Instance* cur = instance(instanceId)) {
                for (auto it = copy.mods.begin(); it != copy.mods.end(); ++it)
                    cur->mods.insert(it.key(), it.value());
                instances.save(*cur);
            }
            emit modsChanged(instanceId);
            if (ok)
                emit notice("Installed " + project.title);
            else
                emit error("Could not install " + project.title, err);
        });
    });
}

void AppCore::removeMod(const QString& instanceId, const ModFile& mod)
{
    Instance* inst = instance(instanceId);
    if (!inst)
        return;
    QFile::remove(mod.path);
    for (auto it = inst->mods.begin(); it != inst->mods.end();) {
        if (it->file == mod.baseName)
            it = inst->mods.erase(it);
        else
            ++it;
    }
    instances.save(*inst);
    emit modsChanged(instanceId);
}

void AppCore::setModEnabled(const QString& instanceId, const ModFile& mod, bool enabled)
{
    QString err;
    if (!InstanceManager::setModEnabled(mod, enabled, err))
        emit error("Could not change mod", err);
    emit modsChanged(instanceId);
}

int AppCore::addModFiles(const QString& instanceId, const QStringList& paths)
{
    Instance* inst = instance(instanceId);
    if (!inst)
        return 0;
    QDir().mkpath(inst->modsDir());
    int n = 0;
    for (const QString& p : paths) {
        const QString target = inst->modsDir() + "/" + QFileInfo(p).fileName();
        if (QFileInfo::exists(target))
            QFile::remove(target);
        if (QFile::copy(p, target))
            ++n;
    }
    emit modsChanged(instanceId);
    return n;
}

// ------------------------------------------------------------------ launching

bool AppCore::isRunning(const QString& id) const
{
    GameSession* s = m_sessions.value(id);
    return s && s->isRunning();
}

int AppCore::runningCount() const
{
    int n = 0;
    for (auto* s : m_sessions)
        n += s->isRunning() ? 1 : 0;
    return n;
}

void AppCore::setTask(const QString& id, const QString& stage, int done, int total)
{
    m_taskInstance = id;
    m_taskStage = stage;
    m_taskDone = done;
    m_taskTotal = total;
    emit taskChanged();
}

void AppCore::cancelTask()
{
    if (busy()) {
        m_cancel = true;
        m_taskStage = "Cancelling…";
        emit taskChanged();
    }
}

void AppCore::stop(const QString& id)
{
    if (GameSession* s = m_sessions.value(id)) {
        m_stopping.insert(id);
        s->stop();
    }
}

GameSession* AppCore::freshSession(const QString& id)
{
    delete m_sessions.take(id);
    auto* s = new GameSession(id, this);
    m_sessions.insert(id, s);
    connect(s, &GameSession::line, this, [this, id](const QString& l) { emit sessionLine(id, l); });
    connect(s, &GameSession::started, this, &AppCore::sessionsChanged);
    connect(s, &GameSession::finished, this, [this, id](int code, qint64 secs) {
        if (Instance* i = instance(id)) {
            i->playSeconds += secs;
            instances.save(*i);
        }
        emit sessionsChanged();
        emit instancesChanged();
        const bool requested = m_stopping.remove(id);
        if (code != 0 && secs < 15 && !requested)
            emit error("Minecraft closed unexpectedly",
                       QStringLiteral("The game exited with code %1. Check the Logs tab of the instance for details.").arg(code));
    });
    emit sessionsChanged();
    return s;
}

void AppCore::logTo(const QString& id, const QString& text)
{
    if (GameSession* s = m_sessions.value(id))
        s->info(text);
}

void AppCore::play(const QString& id)
{
    Instance* instPtr = instance(id);
    if (!instPtr || isRunning(id))
        return;
    if (busy()) {
        emit error("Please wait", "Another instance is being prepared right now.");
        return;
    }
    const Account* accPtr = currentAccount();
    if (!accPtr) {
        emit needAccount();
        return;
    }

    Instance inst = *instPtr;
    inst.lastPlayed = QDateTime::currentSecsSinceEpoch();
    instances.save(inst);
    emit instancesChanged();

    Account acc = *accPtr;
    const int accIndex = accounts.selected;
    LaunchRequest req;
    req.rootDir = settings.gameDir;
    req.gameDir = inst.dir;
    req.javaPath = settings.javaPath;
    req.memoryMb = settings.memoryMb;
    req.extraJvmArgs = settings.extraJvmArgs;
    for (const auto& v : versions)
        req.manifest.insert(v.id, v);
    const QString clientId = settings.clientId;

    freshSession(id)->info(QStringLiteral("Preparing %1 (%2 %3) for %4")
                               .arg(inst.name, inst.loaderLabel(), inst.mcVersion, acc.username));
    m_cancel = false;
    setTask(id, "Preparing", 0, 0);

    const LauncherSettings settingsCopy = settings;
    runInBackground([this, id, inst, acc, accIndex, req, clientId, settingsCopy]() mutable {
        auto log = [this, id](const QString& s) { runOnMain([this, id, s] { logTo(id, s); }); };
        auto stage = [this, id](const QString& s, int d, int t) {
            runOnMain([this, id, s, d, t] {
                if (m_taskInstance == id && m_taskStage != "Cancelling…")
                    setTask(id, s, d, t);
            });
        };
        auto fail = [this, id](const QString& e) {
            runOnMain([this, id, e] {
                logTo(id, "ERROR: " + e);
                setTask({}, {}, 0, 0);
                if (e != "Cancelled")
                    emit error("Could not start the game", e);
            });
        };
        QString err;

        if (acc.isMicrosoft() && acc.expiresAt < QDateTime::currentSecsSinceEpoch() + 300) {
            stage("Refreshing Microsoft session", 0, 0);
            if (!MsAuth::refreshAccount(clientId, acc, err))
                return fail(err);
            runOnMain([this, acc, accIndex] {
                if (accIndex >= 0 && accIndex < accounts.accounts.size()
                    && accounts.accounts[accIndex].uuid == acc.uuid) {
                    accounts.accounts[accIndex] = acc;
                    saveAccounts();
                }
            });
        }
        req.account = acc;
        req.versionId = inst.mcVersion;

        if (inst.isFabric()) {
            stage("Installing Fabric", 0, 0);
            if (!Fabric::ensureProfile(req.rootDir, inst, inst.managed, req.versionId, err))
                return fail(err);
        }
        if (inst.managed) {
            stage("Updating optimizations", 0, 0);
            if (!Modrinth::syncObsidianMods(inst, log, err, &m_cancel))
                return fail(err);
            if (!QuickPlay::ensureObsidianCore(inst, err))
                log("Obsidian Core: " + err);
        }
        runOnMain([this, inst] {
            if (Instance* cur = instance(inst.id)) {
                cur->loaderVersion = inst.loaderVersion;
                for (auto it = inst.mods.begin(); it != inst.mods.end(); ++it)
                    cur->mods.insert(it.key(), it.value());
                instances.save(*cur);
                emit modsChanged(inst.id);
            }
        });

        // Show friendlier progress: collapse thousands of updates per stage.
        auto last = std::make_shared<QPair<QString, int>>();
        auto progress = [stage, last](const QString& s, int d, int t) {
            const int pct = t > 0 ? d * 100 / t : -1;
            if (s == last->first && pct == last->second && d != t)
                return;
            *last = {s, pct};
            stage(s, d, t);
        };
        GameInstaller installer(req, log, progress, &m_cancel);
        LaunchCommand cmd;
        if (!installer.prepare(cmd, err))
            return fail(err);
        const QString token = acc.accessToken;
        QuickPlay::saveCommand(inst, settingsCopy, acc, cmd);
        if (QuickPlay::applyAot(inst, cmd) == QuickPlay::AotMode::Record)
            cmd.args = cmd.args.mid(2); // only the desktop shortcut runs the one-time learning start
        runOnMain([this, id, cmd, token] {
            setTask({}, {}, 0, 0);
            if (m_cancel) {
                logTo(id, "Cancelled.");
                return;
            }
            startSession(id, cmd, token);
        });
    });
}

void AppCore::startSession(const QString& id, const LaunchCommand& cmd, const QString& token)
{
    GameSession* s = m_sessions.value(id);
    if (!s)
        s = freshSession(id);
    s->start(cmd, token);
    emit sessionsChanged();
}
