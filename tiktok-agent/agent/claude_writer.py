"""Claude als Social-Media-Texter: Beschreibung + Hashtags zu einem Video, und Video-Ideen."""

from __future__ import annotations

import base64
import json

import anthropic

MODELS = {
    "claude-opus-5-5": "Claude Opus 5.5 – beste Qualität (≈ 1–3 Cent pro Post)",
    "claude-sonnet-5-5": "Claude Sonnet 5.5 – sehr gut, günstiger (≈ 0,5–1,5 Cent pro Post)",
    "claude-haiku-5-5": "Claude Haiku 5.5 – schnell & sehr günstig (≈ 0,1 Cent pro Post)",
}
# Modelle mit serverseitigem Ersatzmodell, falls eine Anfrage abgelehnt wird
_FALLBACK_MODELS = {"claude-opus-5-5", "claude-sonnet-5-5"}

CAPTION_SCHEMA = {
    "type": "object",
    "properties": {
        "caption": {"type": "string", "description": "Beschreibungstext ohne Hashtags"},
        "hashtags": {"type": "array", "items": {"type": "string"}, "description": "ohne #-Zeichen"},
        "reason": {"type": "string", "description": "ein Satz, warum dieser Text funktioniert"},
    },
    "required": ["caption", "hashtags", "reason"],
    "additionalProperties": False,
}

IDEAS_SCHEMA = {
    "type": "object",
    "properties": {
        "ideas": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "title": {"type": "string"},
                    "hook": {"type": "string", "description": "erster Satz / erste 2 Sekunden"},
                    "script": {"type": "string", "description": "kurzer Ablauf zum Filmen"},
                    "caption": {"type": "string"},
                    "hashtags": {"type": "array", "items": {"type": "string"}},
                },
                "required": ["title", "hook", "script", "caption", "hashtags"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["ideas"],
    "additionalProperties": False,
}

MAX_CAPTION = 2200  # TikTok-Grenze für den Beschreibungstext


class WriterError(Exception):
    pass


def make_client(settings: dict) -> anthropic.Anthropic:
    """API-Schlüssel aus den Einstellungen, sonst ANTHROPIC_API_KEY bzw. `ant auth login`."""
    key = settings.get("anthropic_api_key") or None
    return anthropic.Anthropic(api_key=key) if key else anthropic.Anthropic()


def persona_prompt(settings: dict) -> str:
    p = settings["persona"]
    lines = [
        "Du bist ein erfahrener TikTok-Social-Media-Manager und schreibst für einen einzelnen Creator.",
        f"Sprache: {p['language'] or 'Deutsch'}.",
        f"Thema/Nische des Kanals: {p['niche'] or 'nicht festgelegt – leite es aus dem Video ab'}.",
        f"Zielgruppe: {p['audience'] or 'allgemein'}.",
        f"Tonfall: {p['tone'] or 'locker'}.",
        "Emojis sparsam einsetzen." if p.get("emojis") else "Keine Emojis verwenden.",
    ]
    if p.get("cta"):
        lines.append(f"Baue diese Handlungsaufforderung natürlich ein: {p['cta']}")
    if p.get("extra"):
        lines.append(f"Weitere Wünsche des Creators: {p['extra']}")
    lines += [
        "Regeln: Schreibe nur, was im Video zu sehen ist oder in der Notiz steht – erfinde keine Fakten, "
        "Preise, Versprechen oder Personen. Kein Clickbait, das das Video nicht einlöst. "
        "Die Beschreibung beginnt mit einem starken ersten Satz (Hook), ist kurz (meist 1–3 Sätze) "
        "und enthält keine Hashtags – die kommen separat.",
        "Hashtags: 3–6 passende, eher spezifische als generische; ohne #-Zeichen.",
    ]
    return "\n".join(lines)


def _call(settings: dict, client, system: str, content: list, schema: dict, effort: str) -> dict:
    model = settings.get("model") or "claude-opus-5-5"
    kwargs = dict(
        model=model,
        max_tokens=16000,
        system=system,
        messages=[{"role": "user", "content": content}],
        output_config={"effort": effort, "format": {"type": "json_schema", "schema": schema}},
    )
    try:
        if model in _FALLBACK_MODELS:
            resp = client.beta.messages.create(
                betas=["server-side-fallback-2026-07-01"], fallbacks="default", **kwargs)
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


def _clean_tags(tags: list[str], fixed: str) -> list[str]:
    out: list[str] = []
    for t in [*(fixed or "").replace(",", " ").split(), *tags]:
        t = t.strip().lstrip("#").replace(" ", "")
        if t and t.lower() not in {x.lower() for x in out}:
            out.append(t)
    return out[:10]


def full_text(caption: str, hashtags: list[str]) -> str:
    """Beschreibung + Hashtags in TikTok-Form, gekürzt auf das Zeichenlimit."""
    tags = " ".join(f"#{t}" for t in hashtags)
    text = f"{caption.strip()}\n\n{tags}".strip() if tags else caption.strip()
    return text[:MAX_CAPTION]


def write_caption(settings: dict, frames: list[bytes], filename: str, note: str,
                  duration: float | None, client=None) -> dict:
    client = client or make_client(settings)
    content: list = []
    for jpg in frames:
        content.append({"type": "image", "source": {"type": "base64", "media_type": "image/jpeg",
                                                    "data": base64.standard_b64encode(jpg).decode()}})
    info = [f"Dateiname: {filename}"]
    if duration:
        info.append(f"Länge: {duration:.0f} Sekunden")
    if note:
        info.append(f"Notiz des Creators zum Video: {note}")
    if frames:
        info.append(f"Oben siehst du {len(frames)} Standbilder aus dem Video (Anfang, Mitte, Ende).")
    else:
        info.append("Es liegen keine Standbilder vor – stütze dich auf Dateiname und Notiz.")
    info.append("Schreibe Beschreibung und Hashtags für dieses TikTok-Video.")
    content.append({"type": "text", "text": "\n".join(info)})

    data = _call(settings, client, persona_prompt(settings), content, CAPTION_SCHEMA, effort="low")
    tags = _clean_tags(data.get("hashtags", []), settings["persona"].get("fixed_hashtags", ""))
    return {"caption": data.get("caption", "").strip(), "hashtags": tags, "reason": data.get("reason", "")}


def video_ideas(settings: dict, wish: str = "", count: int = 5, client=None) -> list[dict]:
    client = client or make_client(settings)
    text = (f"Schlage {count} konkrete TikTok-Video-Ideen für diesen Kanal vor, die ich mit dem Handy "
            "selbst filmen kann. Jede Idee mit Titel, Hook (erste 2 Sekunden), kurzem Ablauf zum Filmen, "
            "fertiger Beschreibung und Hashtags.")
    if wish:
        text += f"\nWunsch für diese Ideen: {wish}"
    data = _call(settings, client, persona_prompt(settings), [{"type": "text", "text": text}],
                 IDEAS_SCHEMA, effort="medium")
    ideas = data.get("ideas", [])
    for idea in ideas:
        idea["hashtags"] = _clean_tags(idea.get("hashtags", []), settings["persona"].get("fixed_hashtags", ""))
    return ideas
