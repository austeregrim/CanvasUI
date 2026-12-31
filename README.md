# CanvasUI

A native Android (Jetpack Compose) layered painting and ComfyUI AI studio inspired by **Krita AI Diffusion**. Licensed under the GNU General Public License v3.0 — see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Screenshots

| Landscape Workspace (AI Studio) |
| :---: |
| ![CanvasUI Landscape Workspace](docs/screenshots/workspace-landscape.png) |

| Portrait Workspace (Layers) | Styles & Downloads |
| :---: | :---: |
| ![CanvasUI Portrait Workspace with Layers](docs/screenshots/workspace-portrait.png) | ![CanvasUI Styles and Downloads](docs/screenshots/styles-downloads.png) |

## Features

- **Layered Canvas**: Multi-layer stack with visibility, opacity, merge down, undo/redo, and pressure-sensitive stylus support with palm rejection.
- **Safe Default Tools**: Opens in **Pan** mode to prevent accidental strokes, alongside **AI Mark**, **Unmark**, **Box Select**, **Lasso**, **Brush**, **Eraser**, and **Picker**.
- **AI Work Modes**: **Generate**, **Refine**, **Edit** (*Inpaint Fill*, *Inpaint Remove*, *Outpaint*, *Instruction Edit*), and **Upscale** (*Simple* & *Tiled Refine*).
- **Control Layers**: Architecture-aware ControlNet and IP-Adapter selection (SDXL, Illustrious/NoobAI, SD 1.5, Flux, SD3) with automatic `SetUnionControlNetType` wrapping, `vae` wiring, and explicit `comfyui_controlnet_aux` preprocessor defaults.
- **Krita Interoperability**: OpenRaster (`.ora`) project import/export and bundled Krita AI Diffusion style/sampler presets.
- **Metadata Inspector & Selective Recovery**: Reads CanvasUI PNG/JPEG/WebP metadata, ComfyUI PNG graphs (including FluxGuidance/ConditioningZeroOut traversal), and Automatic1111 parameters, with per-field recovery checkboxes and clipboard copy.
- **Server Diagnostics & Style Management**: Live ComfyUI model/node readiness checks, download guidance, and custom workflow import.

## Optional ComfyUI Helper Plugin

Copy `server-helper/comfyui-canvasui-helper` into your ComfyUI `custom_nodes/` folder and restart ComfyUI to enable direct model downloads with progress bars and custom node installation from the app. See [server-helper/comfyui-canvasui-helper/README.md](server-helper/comfyui-canvasui-helper/README.md).

## Build & Test Locally

```bash
./gradlew testDebugUnitTest assembleDebug
python3 -m unittest discover -s server-helper/comfyui-canvasui-helper -p 'test_*.py'
```

## Automated Releases

Pushing a tag matching `v*` (e.g. `v0.1.0`) or publishing a GitHub Release runs [.github/workflows/build.yml](.github/workflows/build.yml), which:

1. Runs Android unit tests and Python helper tests.
2. Builds and verifies `CanvasUI-<version>.apk` (`apksigner verify`).
3. Packages `comfyui-canvasui-helper-<version>.zip` and generates `SHA256SUMS.txt`.
4. Uploads artifacts and attaches them to the GitHub Release.

### Release Signing (Optional)

By default, CI signs release APKs with the debug keystore so every release is installable out of the box. To sign with your own release keystore, add these GitHub repository secrets:

- `ANDROID_KEYSTORE_BASE64` — base64-encoded `.jks` / `.keystore` file
- `ANDROID_KEYSTORE_USER` — key alias
- `ANDROID_KEYSTORE_PASSWORD` — keystore password
- `ANDROID_KEY_PASSWORD` — (optional) key password, defaults to `ANDROID_KEYSTORE_PASSWORD`
