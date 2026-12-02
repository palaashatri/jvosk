# Design review checklist

The generated rendered icon **and all 14 binary assets** are committed in this branch (PNG exports at 16–1024px, ICO, ICNS, wordmark and social banner). The earlier generic SVG placeholders were removed.

- [x] Export assets and verify PNG/ICO/ICNS file readability
- [x] Check alpha at 16/24/32px (transparent corners, no opaque box or white/black halo; each size has >240 distinct pixels at 16px)
- [ ] Verify glyph legibility at 16/24/32px with a human or vision review (the vision review service was unavailable in the verification environment)
- [ ] Independently generate or upscale higher-fidelity 1024px masters if required for production
- [x] Wire approved art into application launcher, installer and resource build paths: `AppIcons` sets the window/taskbar/dock images from bundled resources, and `scripts/package-release.py` passes a platform `--icon` to `jpackage` (ICO on Windows, ICNS on macOS, PNG on Linux)

The 512px and 1024px exports are derived from a roughly 248px original sheet crop, not separate native-resolution generations. Keep PR in draft until approved; do not merge automatically.
