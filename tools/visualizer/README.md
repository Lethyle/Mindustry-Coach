# Mindustry Map Visualizer

Open a map, inspect a planning case, or follow a desktop game. The viewer runs separately from Mindustry. Python is only needed on the computer running the viewer.

## Run

Download and extract the source ZIP or clone the repository. Run these commands from the repository root with Python 3.11 or newer.

```sh
python -m pip install -r tools/visualizer/requirements.txt
python tools/visualizer
```

For live viewing, install the mod and enter a game. Start the viewer separately on the same computer.

With Mindustry closed, you can still choose **Open** or drag a [NumPy map (`TileData.npy`)](../../docs/playing.md#local-files-and-case-exports) or a [planning case (ZIP)](../../docs/playing.md#local-files-and-case-exports) onto the window. **Latest case** finds the newest ZIP in the current profile.

```sh
python tools/visualizer TileData.npy --layers playable,ore
python tools/visualizer --latest
python tools/visualizer original.zip --save map.png --scale 6
```

Scale is measured in pixels per tile. The GUI saves the full map from the first pane, independent of zoom.

## Inspect ore and flow

Hover over a tile or pin it with a left click. **Tile** shows the recorded resource and, on a plan belt with a sample, its flow in items per second. The **Resources** checkboxes filter the ore colours.

To see flow on the map, choose **Map** and **Plan**, enable **Rates** and zoom in. Only the published plan has per-tile samples. A blank tile has no displayed reading. A measured zero appears as **0.00**. For a PNG with labels, include `plan,rates` in `--layers` and use at least 26 pixels per tile. Larger maps may exceed the PNG size limit.

## Compare routes

![Two stages of the same scrap route in Ground Zero](comparison.png)

1. Open a case and select **Compare**.
2. **From** appears on the left and **To** on the right. Cases with a plan open with **World only** on the left and **Plan** on the right. Choose a recommendation or search stage in either selector. Entries starting with # show the final candidate. **Before** shows its route before simplification when that geometry was recorded and differs. Search numbers refer to attempts made inside the solver and have their own numbering.
3. Pan or zoom either side. Both views stay aligned. Switch to **Difference** to see removed blocks in red, additions in green and changed blocks in gold.

**Difference** counts planned blocks from **From** to **To**. A block present only in **To** is green. A block present only in **From** is red. A different block or orientation at the same position is gold and counts as one change. Swap the selections to reverse the comparison. The world underneath stays unchanged.

Use **World only** on both sides to compare the exported world with the planning snapshot when both are available. Drop two equally sized maps to compare their visible layers. **Channels** displays four consecutive arrays as grayscale images. Select a channel to put it first.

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

Live publication stops in PvP, with fog enabled, or when the viewer heartbeat expires. Maps are limited to four million live tiles and 65,536 overlay records. Use saved cases for exact block names and bridge connections. The live feed classifies drills and belts and groups other construction as blocks.

## Tests

```sh
cd tools/visualizer
python -m unittest discover -s tests
```

The tests create temporary maps. They require neither a running game nor exported player data.
