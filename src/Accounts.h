#pragma once

#include <QStringList>

// `ObsidianClient --account <command>`: the account menu inside Minecraft (Obsidian Core)
// runs these. Each prints one JSON object per line on stdout. Tokens are never printed.
//
//   list                      {"selected":"<uuid>","accounts":[{"type","username","uuid"}...]}
//   select <uuid>             {"ok":true}
//   add-offline <name>        {"ok":true,"account":{...}}   (also selects it)
//   remove <uuid>             {"ok":true}
//   microsoft                 {"event":"code","code":"…","url":"…"} then
//                             {"event":"done","account":{...}} or {"event":"error","message":"…"}
//
// Errors: {"ok":false,"error":"…"}
namespace Accounts {
int cli(const QStringList& args);
}
