#!/usr/bin/env python3
"""Melodix Glass on Spotify's hosted login pages: append preview-web-glass.css to the shipped css_hacks.css.

Display only. The appended rules are scoped to pages where Melodix's protected classic_login.js runs
(html:has(#sf-login-fixed-style)); they never hide, move or disable a control, never touch the login form's
behaviour, and leave Spotify's validation colours alone. Fails closed (no change) on an unexpected input:
the stylesheet must be the published Glass stylesheet, the appended file must match its pin, and the
section must not already be there."""
import hashlib, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
CSS_IN = '5f3bdb4851f03dd9d0ef599992f0e55a2c713bedafbade1a55d3aa7c7686c0ea'  # css_hacks_glass_complet.css
WEB_GLASS = '4909b096db793eb892e3f5d099bd1a9a21f1cfa747de3c79774991c6b3be9d47'
MARKER = 'Melodix Glass on Spotify\'s hosted login pages'


def patched(css, add):
    if hashlib.sha256(css.encode('utf8')).hexdigest() != CSS_IN:
        raise ValueError('unexpected css_hacks.css; no changes made')
    if MARKER in css:
        raise ValueError('login Glass section already present; no changes made')
    if hashlib.sha256(add.encode('utf8')).hexdigest() != WEB_GLASS:
        raise ValueError('unexpected preview-web-glass.css; no changes made')
    return css + add


def apply(root):
    target = Path(root) / 'assets/css_hacks.css'
    out = patched(target.read_text(encoding='utf8'), (HERE / 'preview-web-glass.css').read_text(encoding='utf8'))
    target.write_text(out, encoding='utf8')


if __name__ == '__main__':
    apply(sys.argv[1])
    print('login pages: Melodix Glass section appended')
