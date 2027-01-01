# uSpot ad-blocking attribution

Melodix Windows Rust ports selected Spotify Web Player ad-blocking layers from
[uSpot](https://github.com/Myst1cX/uSpot) by Myst1cX (upstream version 3.2,
GPL-3.0). The extension shell and Firefox APIs are not copied; the Rust/CDP
integration and message relay are Melodix-specific adaptations.

## Components and upstream notices

- `hook.js` is ported as `src/uspot-hook.js`. It retains the upstream
  attribution header. Its ad-state and audio-file-ID collection is adapted
  from SpotiDuck's `ad_state_hook.js` (23fpsz, GPL-3.0); related playback
  state handling follows Myspoti (kota-zo, GPL-3.0).
- The panel-scoped ad-break detector in `src/uspot-ad-break.js` is adapted
  from uSpot's `content_script.js`. Its selectors are credited upstream to
  Blockify (nfmlkliedggdodlbgghmmchhgckjoaml).
- `src/uspot-noop-1s.mp4.b64` is the base64 representation of uSpot's upstream
  `noop-1s.mp4`; decoding it produces bytes identical to the upstream asset. uSpot identifies this file and the four
  Spotify audio-ad URL rules as copied from uBlock Origin's bundled filter
  list / web-accessible resource (Copyright © Raymond Hill and contributors,
  GPLv3). The corresponding license is included at
  `THIRD_PARTY_LICENSES/uBlock-Origin-GPLv3.txt`.
- `src/uspot-relay.js`, the CDP interception, validation, and Rust glue are
  written for Melodix and are not copied from the extension's background
  script or Firefox APIs.

## License compatibility

The Windows Rust package is licensed GPL-3.0-only, compatible with the GPLv3
components and asset above. Keep this attribution and the included third-party
license with source and binary distributions. See the upstream project for
its complete credits and any additional notices:
https://github.com/Myst1cX/uSpot/blob/main/CREDITS.md
