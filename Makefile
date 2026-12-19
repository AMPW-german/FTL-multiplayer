.PHONY: run test debug rich randomize window icon release web

# `ftl.dat`'s location: XFTL_DATAFILE if it's set, or else a copy (or a
# link) in this directory, which git ignores
DATAFILE ?= $(or $(XFTL_DATAFILE),$(CURDIR)/ftl.dat)

# The window size for `make window` (by default the window is 1920x1080)
WIDTH = 1920
HEIGHT = 1020

# Where to keep the saved game instead of the usual one,
# to play a separate game without touching it
SAVE_DIR = /tmp/ftl-multiplayer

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

# Run the tests (see doc/tools/tests.md), or only some of them:
# make test TESTS='*CrewTest'. The totals are in build/test-results/test/.
TESTS =
test:
	$(PARAM1) ./gradlew test $(if $(TESTS),--tests '$(TESTS)')

# Play in a window of a fixed size: make window WIDTH=1600 HEIGHT=1000
window:
	XFTL_WINDOW_SIZE=$(WIDTH)x$(HEIGHT) XFTL_DEBUG=1 $(RUNNER)

# Render the default player ship as it looks in the hangar, and make the
# game's icons from it (tools/release/icon/, and the window icon). See
# doc/tools/release.md.
ICON_RENDER = $(CURDIR)/tools/release/ftl-multiplayer-hangar.png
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
ICONS = tools/release/icon/ftl-multiplayer.png tools/release/icon/ftl-multiplayer.ico
$(ICONS):
	$(MAKE) icon

release: $(ICONS)
	./gradlew fatJar -PxftlVersion=$(VERSION)
	python3 tools/release/package.py $(VERSION)

# The browser version (a prototype, see web/): compile it with TeaVM, and
# serve it on http://localhost:8000, where it asks for your ftl.dat
web:
	./gradlew :web:site
	python3 -m http.server --directory web/build/site 8000
