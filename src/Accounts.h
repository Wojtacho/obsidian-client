#pragma once

#include <QStringList>

// `ObsidianClient --account <command>`: the account menu inside Minecraft (Obsidian Core)
// runs these. Each prints one JSON object per line on stdout. Only `session` prints a token (to the
// game that runs it, so it can switch accounts without restarting); the others never do.
//
//   list                      {"selected":"<uuid>","accounts":[{"type","username","uuid"}...]}
//   select <uuid>             {"ok":true}
//   add-offline <name>        {"ok":true,"account":{...}}   (also selects it)
//   remove <uuid>             {"ok":true}
//   session <uuid>            {"ok":true,"session":{"type","username","uuid","accessToken","xuid"}}
//                             (selects it; refreshes a Microsoft token that is about to expire)
//   client-id                 {"clientId":"…"}               (Azure app ID for Microsoft login, "" if none)
//   set-client-id <id>        {"ok":true}                    (empty id clears it)
//   microsoft                 {"event":"code","code":"…","url":"…"} then
//                             {"event":"done","account":{...}} or {"event":"error","message":"…"}
//
// Errors: {"ok":false,"error":"…"}
namespace Accounts {
int cli(const QStringList& args);
}
