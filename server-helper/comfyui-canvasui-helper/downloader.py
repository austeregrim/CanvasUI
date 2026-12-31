"""Zero-dependency model & custom-node download manager for CanvasUI."""

from __future__ import annotations

import os
import re
import subprocess
import threading
import time
import urllib.parse
import urllib.request
import uuid
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Callable, Dict, List, Optional

ALLOWED_MODEL_FOLDERS = {
    "checkpoints",
    "diffusion_models",
    "unet",
    "loras",
    "vae",
    "text_encoders",
    "clip",
    "clip_vision",
    "controlnet",
    "upscale_models",
    "ipadapter",
    "inpaint",
    "style_models",
}

CHUNK_SIZE = 1024 * 1024  # 1 MiB


@dataclass
class DownloadJob:
    job_id: str
    kind: str  # "model" | "node"
    filename: str
    save_path: str
    url: str
    status: str = "queued"  # queued | downloading | completed | failed | cancelled
    downloaded_bytes: int = 0
    total_bytes: int = 0
    percent: float = 0.0
    speed_bps: int = 0
    error: Optional[str] = None
    created_at: float = 0.0
    updated_at: float = 0.0

    def to_dict(self) -> Dict:
        return asdict(self)


def validate_model_request(url: str, save_path: str, filename: str) -> tuple[str, str, str]:
    url = (url or "").strip()
    if not url.startswith(("http://", "https://")):
        raise ValueError("URL must start with http:// or https://")

    folder = (save_path or "").strip().strip("/").removeprefix("models/").strip("/")
    if folder not in ALLOWED_MODEL_FOLDERS:
        raise ValueError(
            f"Unsupported save_path '{save_path}'. Allowed: {sorted(ALLOWED_MODEL_FOLDERS)}"
        )

    raw_name = (filename or "").strip()
    if not raw_name or ".." in raw_name or "/" in raw_name or "\\" in raw_name:
        raise ValueError("Invalid filename (must be a plain filename without path separators).")

    clean_name = os.path.basename(raw_name)
    if not clean_name or clean_name in {".", ".."}:
        raise ValueError("Invalid filename.")

    return url, folder, clean_name


def validate_github_url(url: str) -> str:
    url = (url or "").strip().rstrip("/")
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme != "https" or parsed.netloc.lower() != "github.com":
        raise ValueError("Custom node URL must be an https://github.com/<owner>/<repo> URL.")
    parts = [p for p in parsed.path.split("/") if p]
    if len(parts) < 2:
        raise ValueError("GitHub URL must include owner and repository name.")
    repo = parts[1].removesuffix(".git")
    if not re.match(r"^[A-Za-z0-9._-]+$", repo):
        raise ValueError("Invalid repository name.")
    return url


def _apply_auth(url: str, headers: Dict[str, str], hf_token: str, civitai_token: str) -> str:
    host = urllib.parse.urlparse(url).netloc.lower()
    if hf_token and "huggingface.co" in host:
        headers["Authorization"] = f"Bearer {hf_token}"
    if civitai_token and "civitai.com" in host:
        parsed = urllib.parse.urlparse(url)
        q = urllib.parse.parse_qs(parsed.query)
        q["token"] = [civitai_token]
        new_query = urllib.parse.urlencode(q, doseq=True)
        url = urllib.parse.urlunparse(parsed._replace(query=new_query))
    return url


class DownloadManager:
    def __init__(
        self,
        models_root: Path,
        custom_nodes_root: Path,
        folder_resolver: Optional[Callable[[str], Path]] = None,
    ):
        self.models_root = Path(models_root)
        self.custom_nodes_root = Path(custom_nodes_root)
        self.folder_resolver = folder_resolver
        self._lock = threading.Lock()
        self._jobs: Dict[str, DownloadJob] = {}
        self._cancel_events: Dict[str, threading.Event] = {}

    def list_jobs(self) -> List[Dict]:
        with self._lock:
            jobs = sorted(self._jobs.values(), key=lambda j: j.created_at, reverse=True)
            return [j.to_dict() for j in jobs]

    def get_job(self, job_id: str) -> Optional[Dict]:
        with self._lock:
            job = self._jobs.get(job_id)
            return job.to_dict() if job else None

    def cancel_job(self, job_id: str) -> bool:
        with self._lock:
            ev = self._cancel_events.get(job_id)
            job = self._jobs.get(job_id)
            if not ev or not job:
                return False
            ev.set()
            if job.status in {"queued", "downloading"}:
                job.status = "cancelled"
                job.updated_at = time.time()
            return True

    def start_model_download(
        self,
        url: str,
        save_path: str,
        filename: str,
        hf_token: str = "",
        civitai_token: str = "",
    ) -> DownloadJob:
        url, folder, clean_name = validate_model_request(url, save_path, filename)
        now = time.time()
        job = DownloadJob(
            job_id=str(uuid.uuid4()),
            kind="model",
            filename=clean_name,
            save_path=folder,
            url=url,
            status="queued",
            created_at=now,
            updated_at=now,
        )
        cancel_ev = threading.Event()
        with self._lock:
            self._jobs[job.job_id] = job
            self._cancel_events[job.job_id] = cancel_ev

        t = threading.Thread(
            target=self._run_model_download,
            args=(job, cancel_ev, hf_token.strip(), civitai_token.strip()),
            daemon=True,
        )
        t.start()
        return job

    def start_node_install(self, url: str) -> DownloadJob:
        url = validate_github_url(url)
        repo_name = url.rstrip("/").split("/")[-1].removesuffix(".git")
        now = time.time()
        job = DownloadJob(
            job_id=str(uuid.uuid4()),
            kind="node",
            filename=repo_name,
            save_path="custom_nodes",
            url=url,
            status="queued",
            created_at=now,
            updated_at=now,
        )
        cancel_ev = threading.Event()
        with self._lock:
            self._jobs[job.job_id] = job
            self._cancel_events[job.job_id] = cancel_ev

        t = threading.Thread(target=self._run_node_install, args=(job, cancel_ev), daemon=True)
        t.start()
        return job

    def _run_model_download(
        self,
        job: DownloadJob,
        cancel_ev: threading.Event,
        hf_token: str,
        civitai_token: str,
    ) -> None:
        dest_dir = (
            self.folder_resolver(job.save_path)
            if self.folder_resolver is not None
            else (self.models_root / job.save_path)
        )
        dest_dir.mkdir(parents=True, exist_ok=True)
        final_path = dest_dir / job.filename
        part_path = dest_dir / f"{job.filename}.part"

        try:
            with self._lock:
                if cancel_ev.is_set():
                    return
                job.status = "downloading"
                job.updated_at = time.time()

            existing = part_path.stat().st_size if part_path.exists() else 0
            headers = {"User-Agent": "CanvasUI-Helper/1.0"}
            if existing > 0:
                headers["Range"] = f"bytes={existing}-"

            req_url = _apply_auth(job.url, headers, hf_token, civitai_token)
            req = urllib.request.Request(req_url, headers=headers)

            with urllib.request.urlopen(req, timeout=60) as resp:
                status_code = getattr(resp, "status", 200)
                mode = "ab" if (existing > 0 and status_code == 206) else "wb"
                if mode == "wb":
                    existing = 0

                content_len = resp.headers.get("Content-Length")
                total = existing + int(content_len) if content_len and content_len.isdigit() else 0

                with self._lock:
                    job.downloaded_bytes = existing
                    job.total_bytes = total
                    job.percent = (existing / total * 100.0) if total > 0 else 0.0

                start_time = time.monotonic()
                bytes_this_run = 0

                with open(part_path, mode) as fh:
                    while True:
                        if cancel_ev.is_set():
                            with self._lock:
                                job.status = "cancelled"
                                job.updated_at = time.time()
                            return
                        chunk = resp.read(CHUNK_SIZE)
                        if not chunk:
                            break
                        fh.write(chunk)
                        bytes_this_run += len(chunk)
                        downloaded = existing + bytes_this_run
                        elapsed = max(time.monotonic() - start_time, 0.001)
                        speed = int(bytes_this_run / elapsed)
                        with self._lock:
                            job.downloaded_bytes = downloaded
                            job.speed_bps = speed
                            if total > 0:
                                job.percent = min(100.0, downloaded / total * 100.0)
                            job.updated_at = time.time()

            part_path.replace(final_path)
            with self._lock:
                job.status = "completed"
                job.percent = 100.0
                job.speed_bps = 0
                job.updated_at = time.time()
        except Exception as exc:
            with self._lock:
                if cancel_ev.is_set():
                    job.status = "cancelled"
                else:
                    job.status = "failed"
                    job.error = str(exc)
                job.speed_bps = 0
                job.updated_at = time.time()

    def _run_node_install(self, job: DownloadJob, cancel_ev: threading.Event) -> None:
        self.custom_nodes_root.mkdir(parents=True, exist_ok=True)
        target_dir = self.custom_nodes_root / job.filename
        try:
            with self._lock:
                if cancel_ev.is_set():
                    return
                job.status = "downloading"
                job.updated_at = time.time()

            if target_dir.exists():
                with self._lock:
                    job.status = "completed"
                    job.percent = 100.0
                    job.updated_at = time.time()
                return

            subprocess.run(
                ["git", "clone", "--depth", "1", job.url, str(target_dir)],
                check=True,
                capture_output=True,
                text=True,
            )

            req_file = target_dir / "requirements.txt"
            if req_file.exists():
                subprocess.run(
                    ["python3", "-m", "pip", "install", "-r", str(req_file)],
                    check=True,
                    capture_output=True,
                    text=True,
                )

            with self._lock:
                job.status = "completed"
                job.percent = 100.0
                job.updated_at = time.time()
        except Exception as exc:
            with self._lock:
                job.status = "failed"
                job.error = str(exc)
                job.updated_at = time.time()
