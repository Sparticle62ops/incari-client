# xray: X-Ray

The world drawn see-through to what you name. The picked blocks stay drawn and everything else
isn't meshed, so they show through stone: ores by default, and lava, chests and spawners if you
turn them on. What's hidden is still there, to mine and collide with. Nothing leaves your client:
the server sees a normal player.

Pairs with Fullbright: what's around the picked blocks is unlit, so caves stay dark without it.

X-Ray meshes the world with Incari's own mesher. The first turn on can take a few seconds while
the mesher's tables build.

| Setting | Kind | Default |
| --- | --- | --- |
| Ores | on/off | on |
| Lava | on/off | off |
| Chests and barrels | on/off | off |
| Spawners | on/off | off |

```sh
./gradlew :features:xray:check
```
