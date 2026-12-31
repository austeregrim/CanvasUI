"""CanvasUI Helper — zero-dependency ComfyUI extension for 1-tap model & node downloads."""

from . import routes  # noqa: F401  (registers PromptServer routes on import)

NODE_CLASS_MAPPINGS = {}
NODE_DISPLAY_NAME_MAPPINGS = {}
__all__ = ["NODE_CLASS_MAPPINGS", "NODE_DISPLAY_NAME_MAPPINGS"]
