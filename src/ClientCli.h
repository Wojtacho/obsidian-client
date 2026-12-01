#pragma once

#include <QStringList>

// Commands Obsidian Core's menus run; they answer with one line of JSON.
namespace ClientCli {
int textures(const QStringList& args); // --textures search|installed|install|remove
int settings(const QStringList& args); // --settings get|set <key> <value>|undo-update|keep-update
int trash(const QStringList& args);    // --trash screenshot|backup <name>: to the desktop's trash
}
