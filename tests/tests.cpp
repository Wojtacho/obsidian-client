// qmake6 tests/tests.pro && make && ./tests   (no network, no Minecraft; writes only to a temporary folder)
#include "Account.h"
#include "Common.h"
#include "Game.h"
#include "Http.h"
#include "Instance.h"
#include "ModUpdates.h"
#include "Settings.h"

#include <QtTest>
#include <thread>

static void write(const QString& path, const QByteArray& data)
{
    QDir().mkpath(QFileInfo(path).path());
    QFile f(path);
    QVERIFY(f.open(QIODevice::WriteOnly));
    f.write(data);
}

static QByteArray read(const QString& path)
{
    QFile f(path);
    return f.open(QIODevice::ReadOnly) ? f.readAll() : QByteArray();
}

class Tests : public QObject {
    Q_OBJECT
    QTemporaryDir m_dir;

private slots:
    void initTestCase()
    {
        qputenv("XDG_DATA_HOME", (m_dir.path() + "/data").toUtf8());
        qputenv("XDG_CONFIG_HOME", (m_dir.path() + "/config").toUtf8());
        QCoreApplication::setApplicationName("ObsidianClient");
        QVERIFY(AccountStore::filePath().startsWith(m_dir.path()));
    }

    void accountsArePrivate()
    {
        AccountStore s;
        s.accounts << Account::makeOffline("First");
        s.selected = 0;
        QVERIFY(s.save());
        for (const QString& f : {AccountStore::filePath(), AccountStore::backupPath()}) {
            const auto p = QFile::permissions(f);
            QVERIFY(!(p & (QFile::ReadGroup | QFile::ReadOther | QFile::WriteGroup | QFile::WriteOther)));
        }
    }

    void damagedAccountsAreKept()
    {
        write(AccountStore::filePath(), "{broken");
        AccountStore s;
        s.load();
        QCOMPARE(s.accounts.size(), 1); // from the second copy
        s.accounts << Account::makeOffline("Second");
        QVERIFY(s.save());
        AccountStore again;
        again.load();
        QCOMPARE(again.accounts.size(), 2);
        const QFileInfo fi(AccountStore::filePath());
        const QStringList aside = fi.dir().entryList({"accounts.json.damaged-*"});
        QCOMPARE(aside.size(), 1);
        QCOMPARE(read(fi.path() + "/" + aside.first()), QByteArray("{broken"));
    }

    void damagedWithoutCopyIsNotOverwritten()
    {
        QFile::remove(AccountStore::backupPath());
        write(AccountStore::filePath(), "also broken");
        AccountStore s;
        s.load();
        QVERIFY(s.accounts.isEmpty());
        s.accounts << Account::makeOffline("New");
        QVERIFY(s.save());
        bool found = false;
        const QDir d = QFileInfo(AccountStore::filePath()).dir();
        for (const QString& f : d.entryList({"accounts.json.damaged-*"}))
            found = found || read(d.filePath(f)) == "also broken";
        QVERIFY(found);
    }

    void removedAccountLeavesNoCopy()
    {
        AccountStore s;
        Account a = Account::makeOffline("Secret");
        a.refreshToken = "refresh-secret";
        s.accounts << a;
        QVERIFY(s.save());
        s.accounts.clear();
        s.selected = -1;
        QVERIFY(s.save());
        QVERIFY(!read(AccountStore::backupPath()).contains("refresh-secret"));
    }

    void downloaderChecksSums()
    {
        const QByteArray good = "right content", bad = "wrong content"; // same size
        QCOMPARE(good.size(), bad.size());
        const QString src = m_dir.path() + "/src.bin", dst = m_dir.path() + "/dst.bin";
        write(src, good);
        write(dst, bad);
        const DownloadTask t{QUrl::fromLocalFile(src).toString(), dst, sha1Hex(good), good.size()};
        QString err;
        QVERIFY(Downloader::run({t}, {}, err));
        QCOMPARE(read(dst), bad); // a normal start only looks at the size
        const int before = Downloader::fetched();
        QVERIFY2(Downloader::run({t}, {}, err, nullptr, 4, true), qPrintable(err));
        QCOMPARE(read(dst), good);
        QCOMPARE(Downloader::fetched() - before, 1);
        QVERIFY(Downloader::run({t}, {}, err, nullptr, 4, true));
        QCOMPARE(Downloader::fetched() - before, 1); // nothing more to repair
    }

    void cancelledDownloadReturns()
    {
        std::atomic_bool cancel{true};
        QString err;
        QVERIFY(!Downloader::run({DownloadTask{"file:///nowhere", m_dir.path() + "/never", {}, 5}}, {}, err, &cancel));
        QCOMPARE(err, QString("Cancelled"));
    }

    void readingDoesNotWriteTheInstance()
    {
        const Instance first = Game::obsidianInstance();
        const QString file = first.dir + "/obsidian-instance.json";
        const QDateTime when = QFileInfo(file).lastModified();
        QTest::qSleep(20);
        Game::obsidianInstance();
        QCOMPARE(QFileInfo(file).lastModified(), when);
    }

    void changesWaitForEachOther()
    {
        std::atomic_bool second{false};
        InstanceLock a;
        QVERIFY(a.take(0));
        std::thread t([&] {
            InstanceLock b;
            second = b.take(50);
        });
        t.join();
        QVERIFY(!second);
    }

    void packStaysInUse()
    {
        const QString f = m_dir.path() + "/options.txt";
        write(f, "fov:0.5\nresourcePacks:[\"vanilla\",\"file/Pack 1.zip\",\"file/Other.zip\"]\n"
                 "incompatibleResourcePacks:[]\nlang:en_us\n");
        QVERIFY(ModUpdates::renamePackInOptions(f, "Pack 1.zip", "Pack 2.zip"));
        QCOMPARE(read(f), QByteArray("fov:0.5\nresourcePacks:[\"vanilla\",\"file/Pack 2.zip\",\"file/Other.zip\"]\n"
                                     "incompatibleResourcePacks:[]\nlang:en_us\n"));
        QVERIFY(ModUpdates::renamePackInOptions(m_dir.path() + "/none.txt", "a", "b"));
    }

    void packUpdateIsUndone()
    {
        Instance i = Game::obsidianInstance();
        TrackedMod now;
        now.file = "Pack 2.zip";
        now.versionId = "v2";
        i.packs.insert("proj", now);
        write(i.packsDir() + "/Pack 2.zip", "new");
        write(i.dir + "/.obsidian/mods-previous/packs/Pack 1.zip", "old");
        write(i.dir + "/options.txt", "resourcePacks:[\"file/Pack 2.zip\"]\n");
        TrackedMod old = now;
        old.file = "Pack 1.zip";
        old.versionId = "v1";
        writeJsonFile(i.dir + "/.obsidian/mods-update.json",
                      {{"status", "untested"},
                       {"changes", QJsonArray{QJsonObject{{"project", "proj"}, {"newFile", "Pack 2.zip"}, {"newVersion", "v2"},
                                                          {"pack", true}, {"old", old.toJson()}}}}});
        QStringList changed;
        QString err;
        QVERIFY2(ModUpdates::undo(i, changed, err), qPrintable(err));
        QCOMPARE(read(i.packsDir() + "/Pack 1.zip"), QByteArray("old"));
        QVERIFY(!QFileInfo::exists(i.packsDir() + "/Pack 2.zip"));
        QCOMPARE(read(i.dir + "/options.txt"), QByteArray("resourcePacks:[\"file/Pack 1.zip\"]\n"));
        QCOMPARE(Game::obsidianInstance().packs.value("proj").versionId, QString("v1"));
    }

    void argFileQuotes()
    {
        QCOMPARE(Game::javaArgFile({"Main", "a b", "q\"\\x"}), QByteArray("\"Main\"\n\"a b\"\n\"q\\\"\\\\x\"\n"));
    }

    void reportsAreCleanedUp()
    {
        const QString d = m_dir.path() + "/reports";
        for (int n = 0; n < 14; ++n) {
            const QString p = QString("%1/crash-%2.txt").arg(d).arg(n);
            write(p, "x");
            QFile f(p);
            QVERIFY(f.open(QIODevice::ReadWrite));
            QVERIFY(f.setFileTime(QDateTime::currentDateTime().addDays(-n * 5), QFileDevice::FileModificationTime));
        }
        Game::removeOldReports(d, "crash-*.txt");
        QCOMPARE(QDir(d).entryList(QDir::Files).size(), 10);
        QVERIFY(QFileInfo::exists(d + "/crash-9.txt")); // old, but among the newest ten
    }
};

QTEST_MAIN(Tests)
#include "tests.moc"
