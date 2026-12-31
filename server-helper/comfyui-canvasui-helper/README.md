# CanvasUI Helper for ComfyUI

A tiny, zero-dependency companion extension for ComfyUI that lets the **CanvasUI** Android app download any Krita AI Diffusion style model (checkpoints, diffusion models, text encoders, VAEs, LoRAs, ControlNets, upscalers) and install custom nodes directly onto your server with **live progress bars** and **Range resume**.

## Install (3 steps)

1. Copy the `comfyui-canvasui-helper` folder into your ComfyUI `custom_nodes` directory:
   ```bash
   cp -r server-helper/comfyui-canvasui-helper /path/to/ComfyUI/custom_nodes/
   ```
2. Restart ComfyUI.
3. In CanvasUI, open **Servers & Diagnostics** and tap **Refresh**. You should see:
   `CanvasUI Helper: Connected (v1.0.0)`.

## Endpoints Added
- `GET  /canvasui/health` — capability check & version
- `POST /canvasui/download_model` — start a model download (with optional `hf_token` / `civitai_token`)
- `GET  /canvasui/downloads` — list active & completed download jobs with progress and speed
- `POST /canvasui/downloads/{job_id}/cancel` — cancel an active download
- `POST /canvasui/install_node` — clone a GitHub custom node & install its `requirements.txt`

## Security Note
Only install on a trusted LAN, Tailscale, or authenticated reverse proxy. `save_path` is strictly allowlisted to standard ComfyUI model folders and path traversal in filenames is rejected.
