# Bundled XKB data (minimal `evdev`/`pc105`/`us` tree)

The compositor embeds this small tree in `libtermux_wayland.so` and extracts
it to a private runtime directory at startup so `libxkbcommon` can compile the
`us` keymap without `/usr/share/X11/xkb` (Android does not ship XKB data).

The files are copied verbatim from Ubuntu 24.04's `xkeyboard-config` package
(`/usr/share/X11/xkb`, package version `2.41-1ubuntu1`), which is distributed
under the MIT/X11-style license used by the XKeyboardConfig project. Only the
files reachable by `rules=evdev`, `model=pc105`, `layout=us` are included.
