#!/usr/bin/env python3
"""Test builds only (PREVIEW_TEST_BUILD=true): fixes the full-screen player progress bar.

Measured on the real layout (density 3.0): the bar started 12 dp outside its column (negative margins), so its own
background ripple, the turquoise halo, was cut at the left edge at 0:00; the thumb (54 px) was offset from the track start
(its centre at 27 px, the track at 48 px); and its centre sat 10 px above the track centre. The fix: no negative margins,
no background (no halo), horizontal padding equal to half the thumb, and a 48 dp touch height (the thumb centres itself).

Only the nativePlayerProgress block changes, in the four player layouts. Refused unless each layout has exactly one such
block with the expected attributes, so the script never fits a different layout by accident. Usage: apply_player_seek_fix.py DECODED_DIR
"""
import pathlib
import sys

LAYOUTS = (
    'res/layout/activity_main.xml',
    'res/layout-w600dp/activity_main.xml',
    'res/layout-land/activity_main.xml',
    'res/layout-w600dp-land/activity_main.xml',
)
START = '            <SeekBar\n                android:id="@id/nativePlayerProgress"'
END = '/>'
OLD = (
    'android:layout_width="fill_parent" android:layout_marginLeft="-12.0dip" android:layout_marginRight="-12.0dip"\n'
    '                android:layout_height="32.0dip"'
)
NEW = (
    'android:layout_width="fill_parent" android:layout_marginLeft="0.0dip" android:layout_marginRight="0.0dip"\n'
    '                android:layout_height="48.0dip"\n'
    '                android:background="@null"\n'
    '                android:paddingLeft="9.0dip"\n'
    '                android:paddingRight="9.0dip"'
)


def patch(text):
    if text.count(START) != 1:
        raise ValueError(f'player progress block found {text.count(START)} times, expected 1; nothing written')
    if 'android:background="@null"' in text[text.index(START):text.index(END, text.index(START))]:
        raise ValueError('player progress block already fixed; nothing written')
    if text.count(OLD) != 1:
        raise ValueError('player progress block does not have the expected geometry; nothing written')
    start = text.index(START)
    end = text.index(END, start)
    block = text[start:end]
    return text[:start] + block.replace(OLD, NEW, 1) + text[end:]


def main(root):
    edited = {}
    for rel in LAYOUTS:
        path = root / rel
        if not path.is_file():
            raise ValueError(f'{rel} missing; nothing written')
        edited[path] = patch(path.read_text(encoding='utf-8'))
    for path, text in edited.items():
        path.write_text(text, encoding='utf-8')
    print('player progress bar fixed in the four player layouts')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('usage: apply_player_seek_fix.py DECODED_DIR')
    try:
        main(pathlib.Path(sys.argv[1]))
    except ValueError as e:
        raise SystemExit(str(e))
