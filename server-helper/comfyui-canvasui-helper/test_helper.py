import functools
import http.server
import os
import tempfile
import threading
import time
import unittest
from pathlib import Path

from downloader import DownloadManager, validate_github_url, validate_model_request


class QuietHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, format, *args):  # noqa: A002
        pass


class DownloadManagerTest(unittest.TestCase):
    def test_validate_model_request_rejects_invalid_folder_and_traversal(self):
        with self.assertRaises(ValueError):
            validate_model_request("https://example.com/a.safetensors", "../evil", "a.safetensors")
        with self.assertRaises(ValueError):
            validate_model_request("https://example.com/a.safetensors", "checkpoints", "../evil.safetensors")
        with self.assertRaises(ValueError):
            validate_model_request("file:///etc/passwd", "checkpoints", "a.safetensors")

        url, folder, name = validate_model_request(
            "https://example.com/model.safetensors",
            "models/diffusion_models",
            "Chroma1-HD.safetensors",
        )
        self.assertEqual(folder, "diffusion_models")
        self.assertEqual(name, "Chroma1-HD.safetensors")
        self.assertTrue(url.startswith("https://"))

    def test_validate_github_url(self):
        with self.assertRaises(ValueError):
            validate_github_url("https://evil.com/owner/repo")
        self.assertEqual(
            validate_github_url("https://github.com/Acly/comfyui-inpaint-nodes/"),
            "https://github.com/Acly/comfyui-inpaint-nodes",
        )

    def test_model_download_completes_from_local_http_server(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            serve_dir = tmp_path / "src"
            models_dir = tmp_path / "models"
            nodes_dir = tmp_path / "custom_nodes"
            serve_dir.mkdir()
            payload = b"canvasui-test-model-bytes" * 2048
            (serve_dir / "demo.safetensors").write_bytes(payload)

            handler = functools.partial(QuietHandler, directory=str(serve_dir))
            httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
            port = httpd.server_address[1]
            t = threading.Thread(target=httpd.serve_forever, daemon=True)
            t.start()
            try:
                mgr = DownloadManager(models_dir, nodes_dir)
                job = mgr.start_model_download(
                    url=f"http://127.0.0.1:{port}/demo.safetensors",
                    save_path="checkpoints",
                    filename="demo.safetensors",
                )
                deadline = time.time() + 10
                while time.time() < deadline:
                    state = mgr.get_job(job.job_id)
                    if state["status"] in {"completed", "failed", "cancelled"}:
                        break
                    time.sleep(0.05)

                final = mgr.get_job(job.job_id)
                self.assertEqual(final["status"], "completed", msg=str(final))
                self.assertEqual(final["percent"], 100.0)
                self.assertEqual((models_dir / "checkpoints" / "demo.safetensors").read_bytes(), payload)
            finally:
                httpd.shutdown()
                httpd.server_close()


if __name__ == "__main__":
    unittest.main()
