package com.melodix.desktop

// The phone's look and lyrics options. Each is read where it acts.
internal var systemFont by pref("look.systemFont", false)
internal var playerVolumeBar by pref("player.volumeBar", true)
internal var animateCover by pref("player.animateCover", true)
internal var playerColours by pref("player.colours", true)
internal var blurOtherLines by pref("lyrics.blur", false)
internal var tapLineToPlay by pref("lyrics.tap", true)
internal var followLyrics by pref("lyrics.follow", true)
internal var lyricsSpacing by pref("lyrics.spacing", 8)
