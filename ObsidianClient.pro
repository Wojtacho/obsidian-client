QT += widgets network svg
CONFIG += c++17 link_pkgconfig
PKGCONFIG += libzip
TARGET = ObsidianClient

SOURCES += \
    src/main.cpp \
    src/Common.cpp \
    src/Http.cpp \
    src/Account.cpp \
    src/Settings.cpp \
    src/MicrosoftAuth.cpp \
    src/GameInstaller.cpp \
    src/GameSession.cpp \
    src/Instance.cpp \
    src/Modrinth.cpp \
    src/AppCore.cpp \
    src/Theme.cpp \
    src/Art.cpp \
    src/Widgets.cpp \
    src/HomeLibrary.cpp \
    src/InstancePage.cpp \
    src/BrowseSettings.cpp \
    src/Dialogs.cpp \
    src/MsLoginDialog.cpp \
    src/MainWindow.cpp \
    src/QuickPlay.cpp

HEADERS += \
    src/Common.h \
    src/Http.h \
    src/Account.h \
    src/Settings.h \
    src/MicrosoftAuth.h \
    src/GameInstaller.h \
    src/GameSession.h \
    src/Instance.h \
    src/Modrinth.h \
    src/AppCore.h \
    src/Theme.h \
    src/Art.h \
    src/Widgets.h \
    src/Pages.h \
    src/MsLoginDialog.h \
    src/MainWindow.h \
    src/QuickPlay.h

RESOURCES += resources/resources.qrc
