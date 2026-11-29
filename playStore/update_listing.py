"""Submit localized full descriptions via the Google Play Developer API."""

import json
import os
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2.service_account import Credentials

APP_EDITS = (
    "https://androidpublisher.googleapis.com/androidpublisher/v3/"
    "applications/de.byte_artist.quickmemoplus/edits"
)
SHORT_DESCRIPTIONS = {
    "de-DE": "Notizen, Einkaufszettel und Aufgaben schnell festhalten.",
    "en-US": "Quickly capture notes, shopping lists, and tasks.",
    "es-419": "Anota ideas, listas de compras y tareas en un instante.",
    "fr-FR": "Notez vos idées, listes de courses et tâches en un instant.",
    "pt-BR": "Anote ideias, listas de compras e tarefas em poucos toques.",
    "ru-RU": "Быстро записывайте идеи, списки покупок и задачи.",
    "zh-TW": "隨手記下靈感、購物清單和待辦事項。",
}


def request(session, method, url, operation, **kwargs):
    response = session.request(method, url, timeout=30, **kwargs)
    if not response.ok:
        try:
            message = response.json().get("error", {}).get("message", response.reason)
        except ValueError:
            message = response.reason
        raise SystemExit(f"{operation} failed (HTTP {response.status_code}): {message}")
    return response.json()


def main():
    descriptions = {
        language: Path(__file__).with_name(f"{language}.txt").read_text(encoding="utf-8").strip()
        for language in SHORT_DESCRIPTIONS
    }
    for language, description in descriptions.items():
        if not 0 < len(description) <= 4000:
            raise SystemExit(f"Invalid description length for {language}: {len(description)}")

    credentials = Credentials.from_service_account_info(
        json.loads(os.environ["PLAY_SERVICE_ACCOUNT"]),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    with AuthorizedSession(credentials) as session:
        edit = request(session, "POST", APP_EDITS, "Create Play edit", json={})
        edit_url = f"{APP_EDITS}/{edit['id']}"
        listing_url = f"{edit_url}/listings"
        listings = request(session, "GET", listing_url, "Read Play listings")
        existing = {listing["language"] for listing in listings.get("listings", [])}

        for language, description in descriptions.items():
            body = {"fullDescription": description}
            method = "PATCH"
            if language not in existing:
                method = "PUT"
                body.update(title="QuickMemo+", shortDescription=SHORT_DESCRIPTIONS[language])
            updated = request(
                session, method, f"{listing_url}/{language}", f"Update {language}", json=body
            )
            if updated.get("fullDescription") != description:
                raise SystemExit(f"Google Play returned a different description for {language}")

        request(session, "POST", f"{edit_url}:commit", "Commit Play edit")
        print(f"Google Play accepted the full descriptions for {', '.join(descriptions)}.")


if __name__ == "__main__":
    main()
