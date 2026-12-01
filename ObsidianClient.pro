QT += widgets network svg
CONFIG += c++17 link_pkgconfig
PKGCONFIG += libzip
TARGET = ObsidianClient

SOURCES += \
    src/main.cpp \
    src/Game.cpp \
    src/Accounts.cpp \
    src/Common.cpp \
    src/Http.cpp \
    src/Account.cpp \
    src/Settings.cpp \
    src/MicrosoftAuth.cpp \
    src/GameInstaller.cpp \
    src/Instance.cpp \
    src/Modrinth.cpp \
    src/ModsCli.cpp \
    src/ClientCli.cpp \
    src/ModUpdates.cpp \
    src/Worlds.cpp

HEADERS += \
    src/Game.h \
    src/Accounts.h \
    src/Common.h \
    src/Http.h \
    src/Account.h \
    src/Settings.h \
    src/MicrosoftAuth.h \
    src/GameInstaller.h \
    src/Instance.h \
    src/Modrinth.h \
    src/ModsCli.h \
    src/ClientCli.h \
    src/ModUpdates.h \
    src/Worlds.h

RESOURCES += resources/resources.qrc
