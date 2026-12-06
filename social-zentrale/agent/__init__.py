"""Social-Zentrale: kostenlose Social-Media-Planung, Auto-Posting und Statistik mit Claude.

Plattformen: TikTok, Instagram, YouTube, Facebook-Seite.
"""

import sys

__version__ = "0.3.0"

# Läuft die Zentrale in der Android-App? (Python dort bringt sys.getandroidapilevel mit)
ANDROID = hasattr(sys, "getandroidapilevel")
