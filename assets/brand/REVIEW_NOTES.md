# Design review checklist

The generated rendered icon **and all 14 binary assets** are committed in this branch (PNG exports at 16–1024px, ICO, ICNS, wordmark and social banner). The earlier generic SVG placeholders were removed.

- [x] Export assets and verify PNG/ICO/ICNS file readability
- [x] Check alpha at 16/24/32px (transparent corners, no opaque box or white/black halo; each size has >240 distinct pixels at 16px)
- [x] Verify glyph legibility at 16/24/32px (AI vision review, 2026-12-07: the microphone silhouette is clear at 32px and readable at 24px; at 16px the gloss and grille are lost and it reads as a teal mark with a dark core. No redesign attempted: the source artwork is 248px and regenerating it needs the original generative source.)
- [x] Decide whether higher-fidelity 1024px masters are required for production (2026-12-07: not required. The largest in-app use is the 512px window/taskbar image loaded by `AppIcons`, and the Linux package also uses `icon-512.png`; 1024px only feeds macOS ICNS and presentation/marketing sizes. The 248px source has no additional detail to recover at those sizes, so a true master would have to be regenerated from the original generative source rather than upscaled.)
- [x] Wire approved art into application launcher, installer and resource build paths: `AppIcons` sets the window/taskbar/dock images from bundled resources, and `scripts/package-release.py` passes a platform `--icon` to `jpackage` (ICO on Windows, ICNS on macOS, PNG on Linux)

The 512px and 1024px exports are derived from a roughly 248px original sheet crop, not separate native-resolution generations. Keep PR in draft until approved; do not merge automatically.
