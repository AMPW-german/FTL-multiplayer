# The trailer

The trailer recorder plays the release trailer, records it into a video,
and quits. It's for the project's site.

## Running it

```sh
rm -rf dist/trailer/save
XFTL_VIDEO=$PWD/dist/trailer XFTL_VIDEO_SIZE=1920x1080 make run SAVE_DIR=dist/trailer/save
```

This records into `dist/trailer/`, in a 1920x1080 window. It needs the
Chonkestrel mod enabled, and `ffmpeg` (`brew install ffmpeg`).

- `XFTL_VIDEO=<directory>` (or `-Dxftl.video=<directory>`): the directory to
  record into. The video's named after the time it was recorded, such as
  `dist/trailer/trailer-20261024-173718.mp4`. It skips the main menu to
  start with the default ship, and gives the player a new stock ship for
  each fight.
- `XFTL_VIDEO_SIZE=<width>x<height>` (or `-Dxftl.video-size`): the window
  size.

The trailer goes in `dist/trailer/`, to watch before putting it on the
site, with a poster (below) of the same name.

Every frame advances the game by exactly a thirtieth of a second, however
long it really took to draw and record, so the video plays smoothly at 30
frames a second. The frames are piped straight into `ffmpeg`, which encodes
an H.264 MP4. Its log goes next to the video while it's recording.

To make a poster for the site (the `.jpg` next to the video), take a frame
from the middle of it:

```sh
ffmpeg -ss 10 -i dist/trailer/trailer-20261024-173718.mp4 -frames:v 1 -q:v 3 dist/trailer/trailer-20261024-173718.jpg
```

## What it records

The trailer recorder records the release trailer, 96 seconds long, into
`dist/trailer/trailer-<time>.mp4` (see `devutil/Trailer.kt`), with a screenshot of each fight next to it
(`trailer-<time>-fight-01.png` and so on, four seconds into it). Rather than
one battle, it's the first six seconds of sixteen fights, each in a new
sector. The hazards build up from each of XFTL's own nebulas on its own,
through every pair of hazards (extreme), every three (catastrophic), to all
four at once (apocalyptic, each with a different nebula), with every kind of
nebula along the way (see [extreme-hazards.md](../game/extreme-hazards.md)).

The player's ship is always stock: the Type As in the hangar's order, then
the Type Bs as far as the sixteen fights go. Each fight's ship is new (see
`InGameState.debugReplacePlayerShip`), with its own crew, systems, weapons
and augments, plus the scripted upgrades the previous fights have added.
The upgrades are stock equipment and stock system levels; anything the
current ship has no room or slots for is left out.

The enemies escalate from two vanilla ships to long and wide ships, then to
two or three hybrids. The hybrid ships are random and printed in the log.
The ships in each fight fit on the screen as in the game (see `FightPlan`):
a wide one only comes with one other ship. The enemy ships' rooms and crew
are shown even in a nebula, they all have the Zoltan Shield Bypass, and
those with teleporters board the player's ship a second and a half into the
fight. Their cloaks take two and a half seconds to get ready, so boarders
can get aboard first.

The crew are put at their stations as each fight starts: one at each system
that can be manned, a boarding party of up to four in the teleporter if the
ship has one by then, and the rest in the medbay. Everyone's weapons are
most of the way charged as each fight starts, so they fire in the few
seconds it's shown. Where the reactor's short (in an ion storm), the weapons
take power from the mind control, hacking, teleporter and cloaking systems
first, then the medbay and shields. The dark nebula's drones stay down, as
they would. It plays in a save directory of its own (`dist/trailer/save`),
emptied first, so it always starts a new game.
