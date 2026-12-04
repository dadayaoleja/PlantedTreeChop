# PlantedTreeChop

[Русский](README.md) · English

Sneak and chop a trunk with an axe. Each completed block break counts as one hit. The trunk stays in place until the counter fills, so several players can work on the same tree. On the final hit, the logs break with the usual Minecraft particles and drops.

If a protection plugin blocks even one log, the whole harvest stops. Progress resets and the trunk stays intact. The plugin does not load chunks to finish a chop or reach into unavailable Folia regions.

## Chopping in game

| The counter resets and the trunk stays intact | The final hit breaks the trunk |
| --- | --- |
| ![The chop counter resets](docs/chop-reset.gif) | ![The trunk breaks and drops its logs](docs/chop-completed.gif) |

[Final hit screenshot](docs/final-hit.png)

## Install

1. Download the JAR from [Releases](https://github.com/x-peria15-svg/PlantedTreeChop/releases) and put it in the server's `plugins/` directory.
2. Start Paper or Folia. The plugin creates `plugins/PlantedTreeChop/config.yml`.
3. Restart after changing settings. When upgrading, keep `trees.yml` to preserve tracked trees and player-placed logs.

The build targets Paper API 1.21.8 and Java 21. Run the server with the Java version required by your server build.

## Configure

| Key | What it does |
| --- | --- |
| `language` | Select `ru` or `en`. |
| `chopping.require-sneak` | Require players to sneak. |
| `chopping.require-permission` | Require `plantedtreechop.use`. |
| `chopping.worlds`, `chopping.tools` | Allow selected worlds or axes. An empty list allows all eligible values. |
| `chopping.natural-trees` | Recognize natural trees. Old records without origin information are kept. |
| `chopping.max-logs` | Limit the number of logs per tree. |
| `chopping.timeout-seconds` | Reset progress after this many seconds without a hit. |
| `chopping.fixed-hits` | Set a fixed hit count. Use `0` for one hit per log. |
| `chopping.durability-per-hit` | Set axe durability used per successful hit. |
| `storage.save-every-seconds` | Set the save interval. |
| `feedback.action-bar` | Toggle the hit counter. |

Natural recognition relies on logs, roots, and leaves, so custom shapes may be missed. Player-placed logs are tracked when the plugin is running.

Build with `mvn -B clean verify`. Licensed under [Apache-2.0](LICENSE).
