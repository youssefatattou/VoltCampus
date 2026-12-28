"""Scénario de recette du simulateur local. Nécessite Playwright et Chromium."""
import csv
import os
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import expect, sync_playwright

url = os.environ.get("CAMPUS_URL", "http://127.0.0.1:4200").rstrip("/")
if urlparse(url).hostname not in {"localhost", "127.0.0.1", "::1"}:
    raise ValueError("Ce test pilote des équipements sur le simulateur local uniquement.")
screens = os.getenv("CAPTURES")
if screens:
    Path(screens).mkdir(parents=True, exist_ok=True)


def capture(name):
    if screens:
        page.screenshot(path=str(Path(screens) / (name + ".png")), full_page=True)


def dashboard():
    response = page.request.get(url + "/api/dashboard")
    assert response.ok, response.status
    return response.json()


def update(path, data):
    result = page.request.put(url + "/api/" + path, data=data)
    assert result.ok, (path, result.status, result.text())


def button(name):
    return page.get_by_role("button", name=name, exact=True)


with sync_playwright() as playwright:
    browser = playwright.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH") or None)
    page = browser.new_page(viewport={"width": 1360, "height": 940}, timezone_id="Europe/Paris")
    page.set_default_timeout(12000)
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.on("console", lambda msg: errors.append(msg.text) if msg.type == "error" else None)
    page.goto(url)
    expect(page.locator(".rooms tbody tr")).to_have_count(10)
    expect(page.locator(".room")).to_have_count(10)
    expect(page.locator("power-chart .series")).to_be_visible()
    state = dashboard()
    assert all(room["online"] for room in state["rooms"])
    assert state["forecast"] and state["forecast"]["trainingRows"] > 0, "Lancer sur une base amorcée après la première prévision."
    print("10 salles, historique et prévision disponibles")
    room = state["rooms"][0]
    settings = state["settings"]
    page.evaluate("document.fonts.ready")
    capture("accueil")
    try:
        page.locator(".room").first.click()
        expect(page.get_by_role("dialog")).to_be_visible()
        for i, field in enumerate(["light", "ac"]):
            toggle = page.get_by_role("switch").nth(i)
            old = toggle.get_attribute("aria-checked") == "true"
            toggle.click()
            expect(toggle).to_have_attribute("aria-checked", str(not old).lower())
            actual = dashboard()["rooms"][0]
            assert actual["mode"] == "MANUAL" and actual[field] != old
        capture("commande")
        if screens:
            page.locator("dialog").screenshot(path=str(Path(screens) / "panneau.png"))
        button("Automatique").click()
        expect(button("Automatique")).to_have_attribute("aria-pressed", "true")
        assert dashboard()["rooms"][0]["mode"] == "AUTO"
        page.keyboard.press("Escape")
        print("Deux commandes manuelles confirmées, puis retour automatique")
        page.locator('nav a[href="#salles"]').click()
        page.get_by_role("searchbox").fill("08")
        expect(page.locator(".rooms tbody .name")).to_have_count(1)
        page.get_by_role("searchbox").fill("")
        page.get_by_label("Filtrer les salles").select_option("free")
        expect(page.locator(".rooms tbody .status").first).to_have_text("Libre")
        page.locator('nav a[href="#historique"]').click()
        button("7 j").click()
        page.get_by_label("Périmètre de l’historique").select_option("4")
        expect(page.locator(".pager")).to_be_visible()
        button("Relevés plus anciens").click()
        expect(page.locator(".pager")).to_contain_text("13")
        capture("historique")
        with page.expect_download() as export:
            page.locator(".actions .primary").click()
        with export.value.path().open(encoding="utf-8-sig") as stream:
            lines = list(csv.reader(stream, delimiter=";"))
        assert len(lines) > 24 and all(row[1] == "Salle 04" for row in lines[1:])
        print("Recherche, filtrage, historique à 7 jours et export CSV vérifiés")
        page.locator('nav a[href="#reglages"]').click()
        field = page.locator("#peakW")
        field.fill("500")
        expect(button("Enregistrer")).to_be_disabled()
        field.fill("1000")
        button("Enregistrer").click()
        expect(page.locator(".toast")).to_have_text("Paramètres enregistrés")
        assert dashboard()["settings"]["peakW"] == 1000
        page.locator('nav a[href="#accueil"]').click()
        expect(page.locator(".warning")).to_contain_text("Pic prévu")
        print("Validation du seuil et alerte de pic vérifiées")
    finally:
        update("settings", settings)
        update("rooms/1", {k: room[k] for k in ("mode", "light", "ac")})

    page.reload()
    expect(page.locator(".floor")).to_be_visible()
    for width in (320, 375, 390, 768, 1024, 1280):
        page.set_viewport_size({"width": width, "height": 860})
        for tab in ("accueil", "salles", "historique", "reglages"):
            page.locator(f'nav a[href="#{tab}"]').click()
            page.wait_for_timeout(130)
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (width, tab)
            if width == 390:
                capture("mobile-" + tab)
            if width == 1280 and tab == "reglages":
                capture("parametres")
    browser.close()
    assert not errors, errors
    print("Navigation sur 6 largeurs, aucun débordement de la page ni erreur JavaScript")
