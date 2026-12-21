# Vendored libxkbcommon (Android static libraries)

`libxkbcommon.a` for `arm64-v8a` and `x86_64`, built from
[xkbcommon 1.8.1](https://github.com/xkbcommon/xkbcommon) with the Android NDK
(27.0.12077973) and linked statically into `libtermux_wayland.so`.

Android has no system `libxkbcommon.so` reachable by the `app_process` loader,
so the compositor must carry its own copy. Only the core library is needed
(no X11, Wayland or docs support).

## Provenance

Built with meson/ninja using an NDK cross file equivalent to:

```ini
[binaries]
c = '<ndk>/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang'
ar = '<ndk>/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar'
strip = '<ndk>/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip'
pkg-config = 'pkg-config'

[host_machine]
system = 'android'
cpu_family = 'aarch64'      # or x86_64
cpu = 'aarch64'
endian = 'little'
```

```bash
meson setup build-arm64 --cross-file android-arm64.ini \
  -Denable-x11=false -Denable-wayland=false -Denable-docs=false \
  -Denable-tools=false -Denable-test=false --buildtype=release
ninja -C build-arm64
cp build-arm64/libxkbcommon.a <abi>/lib/
```

`build.rs` adds `<abi>/lib` to the linker search path on Android and links
`xkbcommon` statically. The library is distributed under the MIT/X11-style
license in [LICENSE](LICENSE).

The matching XKB *data* tree lives in `../xkb-data`.
