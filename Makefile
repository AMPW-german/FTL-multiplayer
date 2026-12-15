.PHONY: art run test debug rich randomize window icon release web strange unhinged events

# `ftl.dat`'s location: XFTL_DATAFILE if it's set, or else a copy (or a
# link) in this directory, which git ignores
DATAFILE ?= $(or $(XFTL_DATAFILE),$(CURDIR)/ftl.dat)

# The window size for `make window` (by default the window is 1920x1080)
WIDTH = 1920
HEIGHT = 1020

# Where to keep the saved game instead of the usual one,
# to play a separate game without touching it
SAVE_DIR = /tmp/chonkestrel

# Show the frames a second in the bottom-left corner, which every target
# that runs the game does; make run SHOW_FPS=0 (or XFTL_SHOW_FPS=0 make run)
# hides them
SHOW_FPS ?= $(or $(XFTL_SHOW_FPS),1)

# Runner shortcut
PARAM1 = XFTL_DATAFILE=$(DATAFILE)
PARAM2 = XFTL_SAVE_DIR=$(if $(SAVE_DIR),$(abspath $(SAVE_DIR)))
PARAM3 = XFTL_SHOW_FPS=$(SHOW_FPS)
PARAMS = $(PARAM1) $(PARAM2) $(PARAM3)
RUNNER = $(PARAMS) ./gradlew run

# The mods the game run from the repo uses, in its saves directory (cache/
# on macOS): if there's no list yet, every target that runs the game makes
# one with the Chonkestrel mod. A relative path in it is relative to
# cache/mods. See README.md.
MOD_ORDER = cache/mods/order.txt
$(MOD_ORDER):
	mkdir -p $(@D)
	echo ../../mods/chonkestrel > $@

# The mod's generated art (see BUILD.md and doc/tools/art.md), which isn't
# kept in git: made from ftl.dat by the scripts in tools/, in this order (it
# decides the order of their blocks in the mod's autoBlueprints.xml.append).
# Every target that runs the game makes it first, if it's missing or a
# script's changed since; `make art` makes it again regardless.
ART = mods/chonkestrel/img/.generated
ART_TOOLS = ship_variants hybrid_ships boss_ships capital_art skill_icons
$(ART): $(ART_TOOLS:%=tools/%.py)
	$(MAKE) art

# They're run by tools/make_art.py, which shows a progress bar, the command
# running and the last line it printed, and keeps their output in
# cache/art.log. The Python they run with: the first of these that has
# Pillow, NumPy and SciPy, trying PYTHON first if it's set (Homebrew's
# newest python3 may not have them, and another python3.11 on the PATH,
# uv's say, may shadow Homebrew's)
ART_PYTHON = $(shell for p in $(PYTHON) python3 python3.13 python3.12 python3.11 /opt/homebrew/bin/python3 /opt/homebrew/bin/python3.1[0-9] /usr/local/bin/python3; do $$p -c 'import PIL, numpy, scipy' 2>/dev/null && { echo $$p; break; }; done)

art:
	@test -n "$(ART_PYTHON)" || { echo "No python3 with Pillow, NumPy and SciPy (tried: $(or $(PYTHON),) python3, python3.11-3.13, /opt/homebrew/bin/python3*): python3 -m pip install pillow numpy scipy (see BUILD.md)"; exit 1; }
	$(ART_PYTHON) tools/make_art.py $(DATAFILE) cache/art.log $(ART_TOOLS)
	touch $(ART)

randomize debug rich run window icon strange unhinged events: $(MOD_ORDER) $(ART)

randomize:
	XFTL_DEBUG=1 XFTL_RANDOMIZE=1 $(RUNNER)

debug:
	XFTL_DEBUG=1 $(RUNNER)

# Debug mode with every system installed and the debug loadout, but the
# systems and reactor at the ship's starting levels
rich:
	XFTL_DEBUG=2 $(RUNNER)

run:
	$(RUNNER)


# The events viewer: a new debug game that plays an event list's events one
# after another, with every blue option open, to read and try them (see
# doc/game/events.md), saved apart from the usual game. `make strange` and
# `make unhinged` play Wild Space's; any other list with
# make events EVENTS=XFTL_MORE_ENGI. They're in Russian (XFTL_LANG, see
# Language), or another language with make strange EVENTS_LANG=en (de, es,
# fr, it); the game's own language option isn't touched.
EVENTS = XFTL_WILD_STRANGE
EVENTS_LANG ?= ru
events:
	XFTL_DEBUG=1 XFTL_EVENTS_DEMO=$(EVENTS) XFTL_LANG=$(EVENTS_LANG) $(PARAM1) $(PARAM3) XFTL_SAVE_DIR=$(abspath cache/events) ./gradlew run
strange:
	$(MAKE) events EVENTS=XFTL_WILD_STRANGE_ALL
unhinged:
	$(MAKE) events EVENTS=XFTL_WILD_UNHINGED_ALL

# Run the tests (see doc/tools/tests.md), or only some of them:
# make test TESTS='*CrewTest'. The totals are in build/test-results/test/.
TESTS =
test:
	$(PARAM1) ./gradlew test $(if $(TESTS),--tests '$(TESTS)')

# Play in a window of a fixed size: make window WIDTH=1600 HEIGHT=1000
window:
	XFTL_WINDOW_SIZE=$(WIDTH)x$(HEIGHT) XFTL_DEBUG=1 $(RUNNER)

# Render the Chonkestrel as it looks in the hangar, and make the game's
# icons from it (tools/release/icon/, and the window icon). See doc/tools/release.md.
ICON_RENDER = $(CURDIR)/tools/release/chonkestrel-hangar.png
icon:
	XFTL_ICON=$(ICON_RENDER) XFTL_WINDOW_SIZE=900x800 $(RUNNER)
	python3 tools/release/make_icon.py $(ICON_RENDER)

# The release's version, as players see it (the build number the OSes see
# is the date, see tools/release/package.py). It's set in gradle.properties, as
# the game shows it too.
VERSION = $(shell sed -n 's/^xftlVersion=//p' gradle.properties)

# Package the game for players, with its own Java: a .dmg for macOS (made on
# a Mac), a .zip for Windows and a .tar.gz for Linux, in dist/release/.
# See doc/tools/release.md.
# The app's icons, which aren't kept in git either: `make icon` makes them
ICONS = tools/release/icon/chonkestrel.icns tools/release/icon/chonkestrel.ico
$(ICONS):
	$(MAKE) icon

release: $(ART) $(ICONS)
	./gradlew fatJar -PxftlVersion=$(VERSION)
	python3 tools/release/package.py $(VERSION)

# The browser version (a prototype, see web/): compile it with TeaVM, and
# serve it on http://localhost:8000, where it asks for your ftl.dat
web:
	./gradlew :web:site
	python3 -m http.server --directory web/build/site 8000
