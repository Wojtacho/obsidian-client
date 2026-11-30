#pragma once

#include <QStringList>

// `ObsidianClient --mods <command>`: the Mods tab of Minecraft's main menu (Obsidian Core) runs these.
// Each prints one JSON object on stdout.
//
//   search <query> [offset]   {"total":n,"mods":[{"id","slug","title","author","description","icon","downloads","installed"}...]}
//   icons <url>...            {"icons":{"<url>":"<png file>"}}      (cdn.modrinth.com only)
//   installed                 {"mods":[{"id","title","file","enabled","managed"}...]}
//   install <project id>      {"ok":true,"files":["new.jar",...]}   (with required dependencies; never replaces a jar)
//   remove <file>             {"ok":true}                           (not the client's own mods)
//   enable|disable <file>     {"ok":true}                           (not the client's own mods; next start)
//
// Errors: {"ok":false,"error":"…"}
namespace ModsCli {
int run(const QStringList& args);
}
