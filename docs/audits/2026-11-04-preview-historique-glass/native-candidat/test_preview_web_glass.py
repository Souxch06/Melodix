#!/usr/bin/env python3
"""apply_preview_web_glass: appends exactly the pinned section to the exact Glass stylesheet, fails closed
otherwise, and the section stays display-only and scoped to Melodix's login pages."""
import hashlib, re, shutil, tempfile, unittest
from pathlib import Path
import apply_preview_web_glass as patch

HERE = Path(__file__).resolve().parent
GLASS = HERE.parent / 'css_hacks_glass_complet.css'
ADD = (HERE / 'preview-web-glass.css').read_text(encoding='utf8')


class WebGlass(unittest.TestCase):
    def project(self, css):
        root = Path(tempfile.mkdtemp()); (root / 'assets').mkdir()
        (root / 'assets/css_hacks.css').write_text(css, encoding='utf8')
        self.addCleanup(shutil.rmtree, root)
        return root

    def test_appends_pinned_section_to_the_published_stylesheet(self):
        base = GLASS.read_text(encoding='utf8')
        root = self.project(base); patch.apply(root)
        self.assertEqual((root / 'assets/css_hacks.css').read_text(encoding='utf8'), base + ADD)
        self.assertEqual(hashlib.sha256(ADD.encode()).hexdigest(), patch.WEB_GLASS)

    def test_fails_closed(self):
        base = GLASS.read_text(encoding='utf8')
        root = self.project(base + '/* drift */')
        with self.assertRaises(ValueError): patch.apply(root)
        self.assertEqual((root / 'assets/css_hacks.css').read_text(encoding='utf8'), base + '/* drift */')
        with self.assertRaises(ValueError): patch.patched(base + ADD, ADD)  # never twice
        with self.assertRaises(ValueError): patch.patched(base, ADD + ' ')  # appended file must match its pin

    def test_scoped_and_display_only(self):
        rules = re.findall(r'([^{}]+)\{([^{}]*)\}', re.sub(r'/\*.*?\*/', '', ADD, flags=re.S))
        self.assertGreater(len(rules), 8)
        for selector, body in rules:
            for part in selector.strip().split(','):
                part = part.strip()
                if part.startswith('@media'): part = part.split('{')[-1].strip()
                self.assertTrue(part.startswith('html:has(#sf-login-fixed-style)'), part)
            # Never hide, move or disable a control, never block a tap.
            self.assertNotRegex(body, r'display\s*:\s*none|visibility\s*:\s*hidden|pointer-events|opacity\s*:\s*0\s*[;!]|position\s*:|(^|[;\s])(top|left|right|bottom|width|height)\s*:')
        # No violet in the login look; Spotify's field edge (grey, red on error) is not overridden.
        self.assertNotRegex(ADD.lower(), r'a78bfa|8b5cf6|7c3aed|#339\b')
        field = re.search(r'input\[data-encore-id="formInput"\],[^{]*\{([^}]*)\}', ADD).group(1)
        self.assertNotIn('box-shadow', field)
        self.assertNotRegex(field, r'(^|[;\s])border(-color)?\s*:')


if __name__ == '__main__':
    unittest.main()
