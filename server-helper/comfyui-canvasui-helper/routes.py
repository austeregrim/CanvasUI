"""HTTP routes registered on ComfyUI's PromptServer instance."""

from __future__ import annotations

from pathlib import Path

from aiohttp import web
import folder_paths
from server import PromptServer

from .downloader import DownloadManager

HELPER_VERSION = "1.0.0"

_models_root = Path(folder_paths.models_dir).resolve()
_custom_nodes_root = Path(folder_paths.base_path) / "custom_nodes"


def _resolve_model_dir(folder: str) -> Path:
    """Resolve destination folder, preferring extra_model_paths.yaml dirs when configured."""
    default_dir = _models_root / folder
    try:
        candidates = [Path(p).resolve() for p in folder_paths.get_folder_paths(folder)]
    except KeyError:
        candidates = []

    # Prefer the first existing non-default path (e.g. /mnt/data/KritaAI/models/<folder> on bakersfield)
    for cand in candidates:
        if cand != default_dir and cand.exists():
            return cand
    if candidates:
        return candidates[0]
    return default_dir


_manager = DownloadManager(
    models_root=_models_root,
    custom_nodes_root=_custom_nodes_root,
    folder_resolver=_resolve_model_dir,
)

routes = PromptServer.instance.routes


@routes.get("/canvasui/health")
async def canvasui_health(_request: web.Request) -> web.Response:
    return web.json_response(
        {
            "ok": True,
            "version": HELPER_VERSION,
            "models_dir": str(_models_root),
            "custom_nodes_dir": str(_custom_nodes_root),
        }
    )


@routes.post("/canvasui/download_model")
async def canvasui_download_model(request: web.Request) -> web.Response:
    try:
        data = await request.json()
        job = _manager.start_model_download(
            url=data.get("url", ""),
            save_path=data.get("save_path", ""),
            filename=data.get("filename", ""),
            hf_token=data.get("hf_token", ""),
            civitai_token=data.get("civitai_token", ""),
        )
        return web.json_response(job.to_dict(), status=200)
    except ValueError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    except Exception as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=500)


@routes.get("/canvasui/downloads")
async def canvasui_list_downloads(_request: web.Request) -> web.Response:
    return web.json_response({"jobs": _manager.list_jobs()})


@routes.get("/canvasui/downloads/{job_id}")
async def canvasui_get_download(request: web.Request) -> web.Response:
    job = _manager.get_job(request.match_info["job_id"])
    if job is None:
        return web.json_response({"ok": False, "error": "Job not found"}, status=404)
    return web.json_response(job)


@routes.post("/canvasui/downloads/{job_id}/cancel")
async def canvasui_cancel_download(request: web.Request) -> web.Response:
    ok = _manager.cancel_job(request.match_info["job_id"])
    if not ok:
        return web.json_response({"ok": False, "error": "Job not found"}, status=404)
    return web.json_response({"ok": True})


@routes.post("/canvasui/install_node")
async def canvasui_install_node(request: web.Request) -> web.Response:
    try:
        data = await request.json()
        job = _manager.start_node_install(url=data.get("url", ""))
        return web.json_response(job.to_dict(), status=200)
    except ValueError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    except Exception as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=500)
