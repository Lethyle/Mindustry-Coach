# Mindustry Map Visualizer

Open a map, inspect a planning case, or follow a desktop game. The viewer runs separately from Mindustry. Python is only needed on the computer running the viewer.

## Run

From the repository root, use Python 3.11 or newer.

```sh
python -m pip install -r tools/visualizer/requirements.txt
python tools/visualizer
```

With no file selected, the viewer waits for a compatible running mod. For a saved map, choose **Open** or drop a NumPy file or planning ZIP onto the window. **Latest case** finds the newest ZIP in the current profile.

```sh
python tools/visualizer TileData.npy --layers playable,ore
python tools/visualizer --latest
python tools/visualizer original.zip --save map.png --scale 6
```

Scale is measured in pixels per tile. The GUI saves the full map from the first pane, independent of zoom. **Pause** freezes updates. Files opened individually reload when they change.

## Compare routes

![Two stages of the same scrap route in Ground Zero](comparison.png)

The left pane shows nine new belts joining the existing line. The right pane shows the same drill after the solver considered nearby deposits. The new route uses 121 belts. Both block counts include the drill.

1. Open a case and select **Compare**.
2. Pick a recommendation or search stage in each selector. Entries starting with # use the candidate report. Search numbers refer to attempts made inside the solver and have their own numbering.
3. Pan or zoom either side. Both views stay aligned. Switch to **Difference** to see removed blocks in red, additions in green and changed blocks in gold.

Use **World only** on both sides to compare the exported world with the planning snapshot when both are available. Drop two equally sized maps to compare their visible layers. **Channels** displays four consecutive arrays as grayscale images. Select a channel to put it first.

The case export determines which controls appear. **Sites** shows candidate drill anchors from a version 4 search grid. **Rates** shows recorded items per second for the published plan at high zoom. The viewer does not simulate alternate routes. An older archive may lack search history or building details. Plain arrays only contain recorded channels. A zero in a reserved channel does not prove the building is absent.

## Controls

| Action | Control |
|---|---|
| Open, reload, save PNG | Ctrl+O, Ctrl+R, Ctrl+S |
| Zoom at cursor | Mouse wheel |
| Pan | Left, right or middle drag |
| Pin a tile | Left click |
| Release pinned tile | Right click or Esc |
| Jump to a tile | Ctrl+G, enter X,Y |
| Copy pinned coordinates | Ctrl+C |
| Previous or next entry | Left or right arrow with the map focused |
| Fit map | Home |
| Hide sidebar | Tab |
| Full screen | F11 |

Coordinates start at the bottom left. In live view, **Follow** centers the map on the game camera. **Mirror** also fits the visible game area. In **Free** mode, enable **Camera** to outline the in-game view while navigating independently.

## Live data

The desktop mod checks for a local viewer in the game's `mods/MindustryCoach` directory. Set `MINDUSTRY_DATA_DIR` to the game data directory if you use a custom profile. The viewer updates a small presence file. The game publishes tiles, camera bounds, queue, active plan, preview paths and available flow estimates through a memory-mapped file. No network connection is required. Other programs with permission to read the profile can read this data.

Live publication stops in PvP, with fog enabled, or when the viewer heartbeat expires. Pause can therefore disconnect a live feed. Resume requests the latest world. Maps are limited to four million live tiles and 65,536 overlay records. Use saved cases for exact block names and bridge connections. The live feed classifies drills and belts and groups other construction as blocks.

## Tests

```sh
cd tools/visualizer
python -m unittest discover -s tests
```

The tests create temporary maps. They require neither a running game nor exported player data.
