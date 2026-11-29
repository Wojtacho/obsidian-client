#include "MainWindow.h"

#include <QApplication>

int main(int argc, char* argv[])
{
    QApplication app(argc, argv);
    QApplication::setApplicationName("ObsidianClient");
    QApplication::setApplicationDisplayName("Obsidian Client");
    QApplication::setApplicationVersion("1.0");

    MainWindow w;
    w.show();
    return app.exec();
}
