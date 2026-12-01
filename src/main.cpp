#include "Accounts.h"
#include "ClientCli.h"
#include "Game.h"
#include "ModsCli.h"
#include "Settings.h"

#include <QApplication>
#include <QCoreApplication>
#include <cstdio>
#include <memory>

static void setAppInfo()
{
    QCoreApplication::setApplicationName("ObsidianClient");
    QCoreApplication::setApplicationVersion("3.0");
}

int main(int argc, char* argv[])
{
    QStringList args;
    for (int i = 1; i < argc; ++i)
        args << QString::fromLocal8Bit(argv[i]);

    // Commands used by Obsidian Core's account menu and for setup: no GUI needed.
    if (QStringList{"--account", "--mods", "--textures", "--settings", "--trash", "--set-client-id"}.contains(args.value(0))) {
        QCoreApplication app(argc, argv);
        setAppInfo();
        if (args.value(0) == "--account")
            return Accounts::cli(args.mid(1));
        if (args.value(0) == "--mods")
            return ModsCli::run(args.mid(1));
        if (args.value(0) == "--textures")
            return ClientCli::textures(args.mid(1));
        if (args.value(0) == "--settings")
            return ClientCli::settings(args.mid(1));
        if (args.value(0) == "--trash")
            return ClientCli::trash(args.mid(1));
        LauncherSettings s;
        s.load();
        s.clientId = args.value(1).trimmed();
        s.save();
        printf("Microsoft client ID %s\n", s.clientId.isEmpty() ? "cleared" : "saved");
        return 0;
    }

    QApplication app(argc, argv);
    setAppInfo();
    QApplication::setApplicationDisplayName("Obsidian Client");
    QApplication::setDesktopFileName("obsidian-client");
    QApplication::setQuitOnLastWindowClosed(false); // windows here are only progress/error popups

    if (args.value(0) == "--install") {
        QString err, path;
        if (!Game::installShortcut(err, &path)) {
            fprintf(stderr, "%s\n", qPrintable(err));
            return 1;
        }
        printf("Installed: %s\n", qPrintable(path));
        return 0;
    }
    // Anything else (including the old `--play obsidian` shortcut): start the game.
    return Game::run(args.value(0) == "--repair");
}
