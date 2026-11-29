#include "MainWindow.h"
#include "QuickPlay.h"
#include "Theme.h"

#include <QApplication>
#include <QPalette>
#include <QStyleFactory>
#include <cstdio>

int main(int argc, char* argv[])
{
    QApplication app(argc, argv);
    QApplication::setApplicationName("ObsidianClient");
    QApplication::setApplicationDisplayName("Obsidian Client");
    QApplication::setApplicationVersion("2.0");
    QApplication::setDesktopFileName("obsidian-client");

    // Desktop shortcuts run `ObsidianClient --play <instance>`: no launcher window, straight into the game.
    const QStringList args = QApplication::arguments();
    const int play = int(args.indexOf("--play"));
    if (play >= 0 && play + 1 < args.size())
        return QuickPlay::run(args[play + 1]);
    const int shortcut = int(args.indexOf("--create-shortcut"));
    if (shortcut >= 0 && shortcut + 1 < args.size()) {
        InstanceManager instances;
        instances.setBaseDir(LauncherSettings::instancesDir());
        instances.load();
        instances.ensureObsidian();
        const Instance* inst = instances.find(args[shortcut + 1]);
        QString err, path;
        if (!inst || !QuickPlay::createShortcut(*inst, err, &path)) {
            fprintf(stderr, "%s\n", qPrintable(inst ? err : "No such instance: " + args[shortcut + 1]));
            return 1;
        }
        printf("%s\n", qPrintable(path));
        return 0;
    }

    // Fusion + a dark palette keeps native dialogs (file pickers, message boxes) on theme.
    QApplication::setStyle(QStyleFactory::create("Fusion"));
    QPalette pal;
    pal.setColor(QPalette::Window, Theme::Bg);
    pal.setColor(QPalette::WindowText, Theme::Text);
    pal.setColor(QPalette::Base, Theme::Sidebar);
    pal.setColor(QPalette::AlternateBase, Theme::Surface);
    pal.setColor(QPalette::Text, Theme::Text);
    pal.setColor(QPalette::Button, Theme::Surface2);
    pal.setColor(QPalette::ButtonText, Theme::Text);
    pal.setColor(QPalette::Highlight, Theme::Accent);
    pal.setColor(QPalette::HighlightedText, Qt::white);
    pal.setColor(QPalette::ToolTipBase, Theme::Surface2);
    pal.setColor(QPalette::ToolTipText, Theme::Text);
    pal.setColor(QPalette::PlaceholderText, Theme::Faint);
    pal.setColor(QPalette::Link, Theme::AccentHover);
    pal.setColor(QPalette::Disabled, QPalette::Text, Theme::Faint);
    pal.setColor(QPalette::Disabled, QPalette::ButtonText, Theme::Faint);
    QApplication::setPalette(pal);
    app.setStyleSheet(Theme::styleSheet());

    MainWindow w;
    w.show();
    return app.exec();
}
