"""Claude als Social-Media-Manager: Texte pro Plattform, Video-Ideen und Statistik-Analyse."""

from __future__ import annotations

import base64
import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

try:
    import anthropic
except ImportError:  # z. B. in der Android-App: API-Modus nicht verfügbar
    anthropic = None

MODELS = {
    "claude-opus-5-5": "Claude Opus 5.5 – beste Qualität (≈ 1–4 Cent pro Beitrag)",
    "claude-sonnet-5-5": "Claude Sonnet 5.5 – sehr gut, günstiger (≈ 0,5–2 Cent pro Beitrag)",
    "claude-haiku-5-5": "Claude Haiku 5.5 – schnell & sehr günstig (≈ 0,1–0,5 Cent pro Beitrag)",
}
TEXT_SOURCES = {
    "claude_code": "Mein Claude-Abo über Claude Code (0 € extra – zählt zum Abo-Kontingent)",
    "manual": "Selbst schreiben (0 €, kein Claude)",
    "api": "Claude-API (eigenes Guthaben, ≈ 0,1–4 Cent pro Beitrag)",
}
# Modelle mit serverseitigem Ersatzmodell, falls eine Anfrage abgelehnt wird
_FALLBACK_MODELS = {"claude-opus-5-5", "claude-sonnet-5-5"}

LIMITS = {"tiktok": 2200, "instagram": 2200, "facebook": 5000, "youtube": 5000}
MAX_TAGS = {"tiktok": 8, "instagram": 15, "facebook": 5, "youtube": 10}

STYLE = {
    "tiktok": "TikTok: sehr kurz (1–2 Sätze), knackiger Hook, Umgangston der Zielgruppe. 3–6 Hashtags.",
    "instagram": "Instagram-Reel: Hook in der ersten Zeile, dann 2–4 kurze Zeilen mit Mehrwert, gern Zeilenumbrüche, "
                 "Handlungsaufforderung am Ende. 5–10 Hashtags.",
    "facebook": "Facebook-Seite: gesprächig, 1–3 Sätze, gern eine Frage an die Community. 0–3 Hashtags.",
    "youtube": "YouTube Shorts: Titel max. 70 Zeichen mit Suchbegriffen und Neugier (kein Clickbait), "
               "Beschreibung 1–3 Sätze mit Schlüsselwörtern. 3–8 Hashtags/Tags.",
}


def _text_schema(with_title: bool) -> dict:
    props = {"caption": {"type": "string", "description": "Text ohne Hashtags"},
             "hashtags": {"type": "array", "items": {"type": "string"}, "description": "ohne #-Zeichen"}}
    if with_title:
        props = {"title": {"type": "string"}, "caption": {"type": "string", "description": "Beschreibung ohne Hashtags"},
                 "hashtags": props["hashtags"]}
    return {"type": "object", "properties": props, "required": list(props), "additionalProperties": False}


def texts_schema(targets: list[str]) -> dict:
    props = {t: _text_schema(t == "youtube") for t in targets}
    props["reason"] = {"type": "string", "description": "ein Satz, warum diese Texte funktionieren"}
    return {"type": "object", "properties": props, "required": list(props), "additionalProperties": False}


IDEAS_SCHEMA = {
    "type": "object",
    "properties": {"ideas": {"type": "array", "items": {
        "type": "object",
        "properties": {"title": {"type": "string"},
                       "hook": {"type": "string", "description": "erster Satz / erste 2 Sekunden"},
                       "script": {"type": "string", "description": "kurzer Ablauf zum Filmen"},
                       "caption": {"type": "string"},
                       "hashtags": {"type": "array", "items": {"type": "string"}}},
        "required": ["title", "hook", "script", "caption", "hashtags"], "additionalProperties": False}}},
    "required": ["ideas"], "additionalProperties": False,
}

ANALYSIS_SCHEMA = {
    "type": "object",
    "properties": {
        "summary": {"type": "string", "description": "2–4 Sätze Gesamtbild"},
        "highlights": {"type": "array", "items": {"type": "string"}, "description": "was gut lief, mit Zahlen"},
        "improvements": {"type": "array", "items": {"type": "string"}, "description": "konkrete Verbesserungen"},
        "best_times": {"type": "string", "description": "Empfehlung für Posting-Zeiten, mit Hinweis auf Datenmenge"},
        "next_ideas": {"type": "array", "items": {"type": "string"}, "description": "3–5 Video-Ideen aus den Daten"},
    },
    "required": ["summary", "highlights", "improvements", "best_times", "next_ideas"],
    "additionalProperties": False,
}


class WriterError(Exception):
    pass


def make_client(settings: dict) -> anthropic.Anthropic:
    """API-Schlüssel aus den Einstellungen, sonst ANTHROPIC_API_KEY bzw. `ant auth login`."""
    if anthropic is None:
        raise WriterError("Die Claude-API ist in dieser Version nicht verfügbar – wähle „Selbst schreiben“.")
    key = settings.get("anthropic_api_key") or None
    return anthropic.Anthropic(api_key=key) if key else anthropic.Anthropic()


def persona_prompt(settings: dict) -> str:
    p = settings["persona"]
    lines = [
        "Du bist ein erfahrener Social-Media-Manager und betreust einen einzelnen Creator.",
        f"Sprache: {p['language'] or 'Deutsch'}.",
        f"Thema/Nische des Kanals: {p['niche'] or 'nicht festgelegt – leite es aus dem Inhalt ab'}.",
        f"Zielgruppe: {p['audience'] or 'allgemein'}.",
        f"Tonfall: {p['tone'] or 'locker'}.",
        "Emojis sparsam einsetzen." if p.get("emojis") else "Keine Emojis verwenden.",
    ]
    if p.get("cta"):
        lines.append(f"Baue diese Handlungsaufforderung natürlich ein: {p['cta']}")
    if p.get("extra"):
        lines.append(f"Weitere Wünsche des Creators: {p['extra']}")
    lines.append("Regeln: Schreibe nur, was im Video zu sehen ist oder in der Notiz steht – erfinde keine Fakten, "
                 "Preise, Versprechen oder Personen. Kein Clickbait, das das Video nicht einlöst. "
                 "Texte enthalten keine Hashtags – die kommen separat, ohne #-Zeichen.")
    return "\n".join(lines)


def claude_code_path() -> str | None:
    return shutil.which("claude")


def _extract_json(text: str) -> dict:
    text = text.strip()
    m = re.search(r"```(?:json)?\s*(\{.*\})\s*```", text, re.S)
    if m:
        text = m.group(1)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise WriterError("Unerwartete Antwort von Claude – bitte erneut versuchen.")
    try:
        return json.loads(text[start:end + 1])
    except json.JSONDecodeError:
        raise WriterError("Unerwartete Antwort von Claude – bitte erneut versuchen.")


def _call_claude_code(system: str, content: list, schema: dict, timeout: float = 300) -> dict:
    """Claude Code ohne Fenster (`claude -p`) – läuft über das Claude-Abo des Nutzers, keine API-Kosten."""
    exe = claude_code_path()
    if not exe:
        raise WriterError("Claude Code wurde nicht gefunden. Installiere Claude Code und melde dich einmal an "
                          "(im Terminal `claude` starten) – oder wähle unter Verbindungen „Selbst schreiben“.")
    with tempfile.TemporaryDirectory(prefix="zentrale-") as tmp:
        names, texts = [], []
        for i, block in enumerate(content):
            if block["type"] == "image":
                ext = {"image/png": ".png", "image/webp": ".webp"}.get(block["source"]["media_type"], ".jpg")
                name = f"bild{i + 1}{ext}"
                Path(tmp, name).write_bytes(base64.standard_b64decode(block["source"]["data"]))
                names.append(name)
            else:
                texts.append(block["text"])
        prompt = system + "\n\n"
        if names:
            prompt += ("Sieh dir zuerst diese Bilddateien im aktuellen Ordner mit dem Read-Werkzeug an: "
                       + ", ".join(names) + "\n\n")
        prompt += "\n\n".join(texts)
        prompt += ("\n\nAntworte ausschließlich mit einem JSON-Objekt (ohne weiteren Text) nach diesem JSON-Schema:\n"
                   + json.dumps(schema, ensure_ascii=False))
        env = {k: v for k, v in os.environ.items() if k not in ("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN")}
        try:
            proc = subprocess.run([exe, "-p", "--output-format", "json", "--allowedTools", "Read",
                                   "--json-schema", json.dumps(schema)],
                                  input=prompt, capture_output=True, text=True, encoding="utf-8",
                                  cwd=tmp, env=env, timeout=timeout)
        except subprocess.TimeoutExpired:
            raise WriterError("Claude Code hat zu lange gebraucht – bitte erneut versuchen.")
        except OSError as e:
            raise WriterError(f"Claude Code konnte nicht gestartet werden: {e}")
    try:
        out = json.loads(proc.stdout)
    except json.JSONDecodeError:
        err = (proc.stderr or proc.stdout or "").strip()[-300:]
        if "login" in err.lower() or "auth" in err.lower():
            raise WriterError("Claude Code ist nicht angemeldet – einmal im Terminal `claude` starten und anmelden.")
        raise WriterError(f"Claude Code meldet einen Fehler: {err or 'keine Ausgabe'}")
    if isinstance(out, list):  # manche Versionen liefern eine Liste von Nachrichten
        out = next((m for m in reversed(out) if isinstance(m, dict) and m.get("type") == "result"), {})
    result = str(out.get("result") or "")
    if out.get("is_error") or proc.returncode != 0:
        low = result.lower()
        if "limit" in low:
            raise WriterError("Dein Claude-Abo-Kontingent ist gerade aufgebraucht – später erneut versuchen.")
        if "login" in low or "auth" in low:
            raise WriterError("Claude Code ist nicht angemeldet – einmal im Terminal `claude` starten und anmelden.")
        raise WriterError(f"Claude Code meldet einen Fehler: {result[:300] or out.get('subtype', 'unbekannt')}")
    structured = out.get("structured_output")
    if isinstance(structured, dict):
        return structured
    return _extract_json(result)


def _call(settings: dict, client, system: str, content: list, schema: dict, effort: str) -> dict:
    source = settings.get("text_source", "claude_code")
    if source == "manual":
        raise WriterError("Im Modus „Selbst schreiben“ ist Claude ausgeschaltet – unter Verbindungen umstellen.")
    if source == "claude_code" and client is None:
        return _call_claude_code(system, content, schema)
    client = client or make_client(settings)
    model = settings.get("model") or "claude-opus-5-5"
    kwargs = dict(model=model, max_tokens=16000, system=system,
                  messages=[{"role": "user", "content": content}],
                  output_config={"effort": effort, "format": {"type": "json_schema", "schema": schema}})
    try:
        if model in _FALLBACK_MODELS:
            resp = client.beta.messages.create(betas=["server-side-fallback-2026-07-01"], fallbacks="default", **kwargs)
        else:
            resp = client.messages.create(**kwargs)
    except anthropic.AuthenticationError:
        raise WriterError("Claude-Zugang ungültig – API-Schlüssel in den Einstellungen prüfen.")
    except anthropic.PermissionDeniedError:
        raise WriterError("Der Claude-Schlüssel hat keine Berechtigung für dieses Modell.")
    except anthropic.NotFoundError:
        raise WriterError(f"Modell {model} nicht gefunden.")
    except anthropic.RateLimitError:
        raise WriterError("Claude ist gerade ausgelastet bzw. Limit erreicht – später erneut versuchen.")
    except anthropic.BadRequestError as e:
        msg = str(e.message)
        if "credit" in msg.lower() or "balance" in msg.lower():
            raise WriterError("Kein Guthaben im Claude-Konto – unter platform.claude.com aufladen.")
        raise WriterError(f"Claude-Anfrage abgelehnt: {msg}")
    except anthropic.APIStatusError as e:
        raise WriterError(f"Claude-Fehler ({e.status_code}): {e.message}")
    except anthropic.APIConnectionError:
        raise WriterError("Keine Verbindung zu Claude – Internet prüfen.")
    except (TypeError, anthropic.AnthropicError) as e:
        if "authentication" in str(e).lower():
            raise WriterError("Kein Claude-Zugang: API-Schlüssel in den Einstellungen eintragen "
                              "(oder einmal `ant auth login` ausführen).")
        raise WriterError(f"Claude-Fehler: {e}")

    if resp.stop_reason == "refusal":
        raise WriterError("Claude hat diesen Inhalt abgelehnt.")
    if resp.stop_reason == "max_tokens":
        raise WriterError("Antwort von Claude war zu lang – bitte erneut versuchen.")
    text = next((b.text for b in resp.content if b.type == "text"), "")
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise WriterError("Unerwartete Antwort von Claude – bitte erneut versuchen.")


def clean_tags(tags: list[str], fixed: str = "", limit: int = 15) -> list[str]:
    out: list[str] = []
    for t in [*(fixed or "").replace(",", " ").split(), *tags]:
        t = str(t).strip().lstrip("#").replace(" ", "")
        if t and t.lower() not in {x.lower() for x in out}:
            out.append(t)
    return out[:limit]


def full_text(platform: str, text: dict, shorts_tag: bool = False) -> str:
    """Fertiger Beschreibungstext inkl. Hashtags, gekürzt auf das Limit der Plattform."""
    tags = list(text.get("hashtags", []))
    if platform == "youtube" and shorts_tag and "shorts" not in {t.lower() for t in tags}:
        tags.append("Shorts")
    tag_str = " ".join(f"#{t}" for t in tags)
    cap = (text.get("caption") or "").strip()
    out = f"{cap}\n\n{tag_str}".strip() if tag_str else cap
    return out[:LIMITS.get(platform, 2200)]


def write_texts(settings: dict, images: list, filename: str, note: str, duration: float | None,
                targets: list[str], client=None, kind: str = "video") -> dict:
    """{"texts": {plattform: {caption, hashtags[, title]}}, "reason": str}

    images: Liste von JPEG-Bytes oder (Bytes, MIME-Typ)."""
    if not targets:
        raise WriterError("Keine Plattform ausgewählt.")
    images = [i if isinstance(i, tuple) else (i, "image/jpeg") for i in images]
    content: list = [{"type": "image", "source": {"type": "base64", "media_type": mime,
                                                  "data": base64.standard_b64encode(b).decode()}} for b, mime in images]
    what = "Bild-Beitrag" if kind == "image" else "Video"
    info = [f"Art: {what}", f"Dateiname: {filename}"]
    if duration:
        info.append(f"Länge: {duration:.0f} Sekunden")
    if note:
        info.append(f"Notiz des Creators: {note}")
    if kind == "image":
        info.append("Das Bild liegt bei. Schreibe kurze Texte (1–2 Sätze genügen)." if images
                    else "Das Bild liegt nicht vor – stütze dich auf Dateiname und Notiz.")
    else:
        info.append(f"Dazu {len(images)} Standbilder aus dem Video (Anfang, Mitte, Ende)." if images
                    else "Es liegen keine Standbilder vor – stütze dich auf Dateiname und Notiz.")
    info.append("Schreibe für jede dieser Plattformen einen eigenen, passenden Text:")
    info += [f"- {STYLE[t]}" for t in targets]
    content.append({"type": "text", "text": "\n".join(info)})

    data = _call(settings, client, persona_prompt(settings), content, texts_schema(targets), effort="low")
    fixed = settings["persona"].get("fixed_hashtags", "")
    texts = {}
    for t in targets:
        d = data.get(t) or {}
        texts[t] = {"caption": (d.get("caption") or "").strip(),
                    "hashtags": clean_tags(d.get("hashtags", []), fixed, MAX_TAGS[t])}
        if t == "youtube":
            texts[t]["title"] = (d.get("title") or "").strip()[:100]
    return {"texts": texts, "reason": data.get("reason", "")}


def video_ideas(settings: dict, wish: str = "", count: int = 5, top_posts: list[str] | None = None,
                client=None) -> list[dict]:
    text = (f"Schlage {count} konkrete Kurzvideo-Ideen (TikTok/Reels/Shorts) für diesen Kanal vor, die ich mit "
            "dem Handy selbst filmen kann. Jede Idee mit Titel, Hook (erste 2 Sekunden), kurzem Ablauf zum Filmen, "
            "fertigem Text und Hashtags.")
    if top_posts:
        text += "\nDiese eigenen Videos liefen bisher am besten:\n" + "\n".join(f"- {t}" for t in top_posts[:8])
    if wish:
        text += f"\nWunsch für diese Ideen: {wish}"
    data = _call(settings, client, persona_prompt(settings), [{"type": "text", "text": text}],
                 IDEAS_SCHEMA, effort="medium")
    ideas = data.get("ideas", [])
    for idea in ideas:
        idea["hashtags"] = clean_tags(idea.get("hashtags", []), settings["persona"].get("fixed_hashtags", ""), 10)
    return ideas


def analyze(settings: dict, summary: dict, client=None) -> dict:
    """Claude wertet die zusammengefassten Statistiken aus (keine Rohdaten, nur Kennzahlen)."""
    text = ("Hier sind die Kennzahlen meiner Social-Media-Kanäle als JSON. Werte sie wie ein ehrlicher "
            "Social-Media-Berater aus: was lief gut (mit Zahlen), was sollte ich ändern, wann sollte ich posten "
            "und welche Videos sollte ich als Nächstes machen. Beziehe dich nur auf die Daten; sag deutlich, "
            "wenn die Datenmenge für eine Aussage zu klein ist.\n\n" + json.dumps(summary, ensure_ascii=False))
    return _call(settings, client, persona_prompt(settings), [{"type": "text", "text": text}],
                 ANALYSIS_SCHEMA, effort="medium")
