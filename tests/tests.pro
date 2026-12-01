QT += widgets network svg testlib
CONFIG += c++17 link_pkgconfig testcase
PKGCONFIG += libzip
TARGET = tests

INCLUDEPATH += ../src
SOURCES += tests.cpp $$files(../src/*.cpp)
SOURCES -= ../src/main.cpp
HEADERS += $$files(../src/*.h)
RESOURCES += ../resources/resources.qrc
