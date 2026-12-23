#!/usr/bin/env python3
import argparse
import os
from pathlib import Path
import numpy as np
from tile_view import Viewer, save_grid

DEFAULT_PATH = str(Path(os.getenv("APPDATA", Path.home())) / "Mindustry/mods/TileData.npy")

# Flexible show configuration:
# Edit this list to control which panels are displayed and in what order.
# Names: 'all', 'playable_ore', 'playable_built',
# 'playable', 'ore', 'factory', 'built', 'friendly_core', 'enemy_core'
SHOW_ORDER = [
    'all',
    'playable_ore',
    'playable_built',
    'playable_factory',
    'playable',
    'ore',
    'factory',
    'built',
    'friendly_core',
    'enemy_core',
]

# If not None, `SHOW_ONLY` overrides `SHOW_ORDER`
# panel name or composite like 'playable_factory'. Set to None to use `SHOW_ORDER`.
#SHOW_ONLY = 'ore'
SHOW_ONLY = None  # e.g., 'playable_ore' or 'playable_cores' or 'all' or 'ch0_ch2'


def main():
    p = argparse.ArgumentParser(description='Visualize Mindustry TileData .npy/.npz files')
    p.add_argument('--file', '-f', default=DEFAULT_PATH, help='Path to TileData .npy or .npz file')
    p.add_argument('--no-flip', action='store_true', help='Do not apply vertical flip; show raw data')
    p.add_argument('--cmap', default='tab20', help='Colormap for ore/factory channels')
    p.add_argument('--save', '-s', help='Optional path to save the visualization as PNG')
    p.add_argument('--dpi', type=int, default=150, help='DPI when saving PNG')
    args = p.parse_args()
    names = [SHOW_ONLY] if SHOW_ONLY else SHOW_ORDER
    if args.save:
        save_grid(args, names)
    else:
        Viewer(args, names).run()


if __name__ == '__main__':
    main()
