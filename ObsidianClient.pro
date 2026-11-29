QT += widgets network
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
    src/MsLoginDialog.cpp \
    src/MainWindow.cpp

HEADERS += \
    src/Common.h \
    src/Http.h \
    src/Account.h \
    src/Settings.h \
    src/MicrosoftAuth.h \
    src/GameInstaller.h \
    src/MsLoginDialog.h \
    src/MainWindow.h
