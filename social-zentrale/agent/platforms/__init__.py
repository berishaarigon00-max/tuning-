"""Alle unterstützten Plattformen."""

from .base import Platform, PlatformError
from .meta import Facebook, Instagram
from .tiktok import TikTok
from .youtube import YouTube

ORDER = ("tiktok", "instagram", "youtube", "facebook")
CLASSES = {"tiktok": TikTok, "instagram": Instagram, "youtube": YouTube, "facebook": Facebook}


def make_all(store) -> dict[str, Platform]:
    return {k: CLASSES[k](store) for k in ORDER}


__all__ = ["ORDER", "CLASSES", "make_all", "Platform", "PlatformError"]
