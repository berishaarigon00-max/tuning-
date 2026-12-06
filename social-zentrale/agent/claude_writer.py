"""Claude als Social-Media-Manager: Texte pro Plattform, Video-Ideen und Statistik-Analyse."""

from __future__ import annotations

import base64
import json

import anthropic

MODELS = {
    "claude-opus-5-5": "Claude Opus 5.5 – beste Qualität (≈ 1–4 Cent pro Beitrag)",
    "claude-sonnet-5-5": "Claude Sonnet 5.5 – sehr gut, günstiger (≈ 0,5–2 Cent pro Beitrag)",
    "claude-haiku-5-5": "Claude Haiku 5.5 – schnell & sehr günstig (≈ 0,1–0,5 Cent pro Beitrag)",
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


def _call(settings: dict, client, system: str, content: list, schema: dict, effort: str) -> dict:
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


def write_texts(settings: dict, frames: list[bytes], filename: str, note: str, duration: float | None,
                targets: list[str], client=None) -> dict:
    """{"texts": {plattform: {caption, hashtags[, title]}}, "reason": str}"""
    if not targets:
        raise WriterError("Keine Plattform ausgewählt.")
    client = client or make_client(settings)
    content: list = [{"type": "image", "source": {"type": "base64", "media_type": "image/jpeg",
                                                  "data": base64.standard_b64encode(j).decode()}} for j in frames]
    info = [f"Dateiname: {filename}"]
    if duration:
        info.append(f"Länge: {duration:.0f} Sekunden")
    if note:
        info.append(f"Notiz des Creators zum Video: {note}")
    info.append(f"Oben siehst du {len(frames)} Standbilder aus dem Video (Anfang, Mitte, Ende)." if frames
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
    client = client or make_client(settings)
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
    client = client or make_client(settings)
    text = ("Hier sind die Kennzahlen meiner Social-Media-Kanäle als JSON. Werte sie wie ein ehrlicher "
            "Social-Media-Berater aus: was lief gut (mit Zahlen), was sollte ich ändern, wann sollte ich posten "
            "und welche Videos sollte ich als Nächstes machen. Beziehe dich nur auf die Daten; sag deutlich, "
            "wenn die Datenmenge für eine Aussage zu klein ist.\n\n" + json.dumps(summary, ensure_ascii=False))
    return _call(settings, client, persona_prompt(settings), [{"type": "text", "text": text}],
                 ANALYSIS_SCHEMA, effort="medium")
