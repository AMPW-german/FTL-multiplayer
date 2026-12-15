# Art

Almost all of XFTL's new art is made by the scripts in `tools/` from the
vanilla images in `ftl.dat` (cut up, glued together, stretched and
recoloured), rather than drawn, so any of it can be made again. The game's
art is in the Chonkestrel mod, `mods/chonkestrel/img/` (thousands of images), and
none of it is kept in git: `make art` makes it all (see
[BUILD.md](../../BUILD.md)).

## In the mod

| What | Where | Images | Made by |
|---|---|---|---|
| Hybrid enemy ships: the front of one race's ship and the back of another's, and their long and wide versions ([hybrid ships](../game/hybrid-ships.md)) | `img/ship/xftl_hybrid_*` | 2,514 | `tools/hybrid_ships.py` |
| Long and wide versions of the vanilla enemy ships ([ship shapes](../game/ship-shapes.md)) | `img/ship/*_long*`, `img/ship/*_wide*` | 426 | `tools/ship_variants.py` |
| The size 3 bosses, among them the Devourer and the Mainframe's phases with its Firewall ([bosses](../game/bosses.md), [the Mainframe](../game/mainframe.md)) | `img/ship/xftl_boss_*` | 60 | `tools/boss_ships.py` |
| The Silent Capital's hangar over each beacon's background, by its column on the map (see [mainframe.md](../game/mainframe.md#the-silent-capital)): the hangar's background, torn, holed and cracked, covering more of the screen a column at a time, whole at the Mainframe; transparent where there's no hangar | `img/stars/xftl_capital_<column>_<variant>.png` | 18 | `tools/capital_art.py` |
| The Drones skill's icon, 26x26 and white as vanilla's skill icons: vanilla's drones icon from the top bar (`img/ui_icons/icon_drones.png`), where the hacking skill's icon is in its image ([skills](../game/skills.md)) | `img/people/skill_drones_white.png` | 1 | `tools/skill_icons.py` |

Each image of a ship comes as a set: its hull (`_base`), cloak, gibs and
shield, as vanilla's do.

## Remaking it

`make art` runs them all, in the order they must go in (see
[BUILD.md](../../BUILD.md)). Each script reads `ftl.dat` and writes into
the mod (and its layouts and blueprints, for the ships); with
`--preview out/`, it draws a preview into `out/` instead, to look at before
changing the mod, for example:

```sh
python3 tools/hybrid_ships.py ftl.dat --preview out/
```

## Elsewhere

- The game's icon: the window's is `src/main/resources/assets/img/xftl_icon.png`,
  and the app's (for macOS and Windows) are in `tools/release/icon/`, both
  made by `make icon` from the player ship as the hangar shows it (see
  [release](release.md)), and not kept in git either.
- The screenshots and videos aren't art for the game, but are made from it
  (see [screenshots](screenshots.md) and [the trailer](trailer.md)), and
  kept out of this repo.
