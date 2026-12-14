#!/usr/bin/env python3
"""
Zeigt, wo ein Angebot im Prozess steht: Instanzen 01–06, Schritte, wartende Nachrichten,
Incidents (mit Fehlermeldung) und die wichtigsten Variablen. Nur Python-Standardbibliothek.

Aufruf:
  python3 processengine/prozess-status.py                  # die letzten 10 Angebotsabwicklungen
  python3 processengine/prozess-status.py angebot-<UUID>   # Details zu einem Angebot

Live (Proxy Host mit Access List):
  export ENGINE_URL=https://werkmundo-engine.winfprojekt.de/engine-rest
  export ENGINE_USER=...  ENGINE_PASSWORD=...              # Zugang der Access List
Lokal: ENGINE_URL=http://localhost:8085/engine-rest (Standard)

Den Business Key eines Angebots zeigt die App in der Adresszeile (/angebote/<businessKey>/bearbeiten).
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

ENGINE = os.environ.get("ENGINE_URL", "http://localhost:8085/engine-rest").rstrip("/")
USER = os.environ.get("ENGINE_USER")
PASSWORD = os.environ.get("ENGINE_PASSWORD", "")
VARIABLEN = ("ergebnisPositionsermittlung", "positionsermittlungErfolgreich", "ergebnisAngebotsentwurfserstellung",
             "kundenentscheidung", "ergebnisKundenentscheidungseinholung", "documentType", "rechnungsnummer")


def hole(pfad, **parameter):
    url = ENGINE + pfad + ("?" + urllib.parse.urlencode(parameter) if parameter else "")
    anfrage = urllib.request.Request(url)
    if USER:
        token = base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()
        anfrage.add_header("Authorization", "Basic " + token)
    try:
        with urllib.request.urlopen(anfrage, timeout=15) as antwort:
            return json.load(antwort)
    except (urllib.error.URLError, OSError) as fehler:
        sys.exit(f"Engine nicht erreichbar oder Zugang falsch ({url}): {fehler}")


def uebersicht():
    zeilen = hole("/history/process-instance", processDefinitionKey="angebotsabwicklung",
                  sortBy="startTime", sortOrder="desc", maxResults=10)
    if not zeilen:
        print("Noch keine Angebotsabwicklung gestartet.")
    for z in zeilen:
        print(f"{z['startTime'][:19]}  {z['state']:<22} {z['businessKey']}")


def details(business_key):
    instanzen = hole("/history/process-instance", processInstanceBusinessKey=business_key,
                     sortBy="startTime", sortOrder="asc")
    if not instanzen:
        sys.exit(f"Keine Prozessinstanz mit Business Key {business_key}.")
    for inst in instanzen:
        pid = inst["id"]
        ende = f", Ende {inst['endTime'][:19]}" if inst.get("endTime") else ""
        print(f"\n■ {inst['processDefinitionKey']}  {inst['state']}  (Start {inst['startTime'][:19]}{ende})")
        for s in hole("/history/activity-instance", processInstanceId=pid, sortBy="startTime", sortOrder="asc"):
            if not s.get("activityName"):
                continue
            status = "läuft/wartet" if not s.get("endTime") else ("abgebrochen" if s.get("canceled") else "fertig")
            print(f"   {s['startTime'][11:19]}  {status:<13} {s['activityName']}")
        if inst["state"] == "ACTIVE":
            for w in hole("/event-subscription", processInstanceId=pid):
                print(f"   ⏳ wartet auf: {w.get('eventName') or w['eventType']}")
            for i in hole("/incident", processInstanceId=pid):
                print(f"   ✖ INCIDENT an {i['activityId']}: {i.get('incidentMessage')}")
        for v in hole("/history/variable-instance", processInstanceId=pid):
            if v["name"] in VARIABLEN:
                print(f"   · {v['name']} = {v.get('value')}")


if __name__ == "__main__":
    details(sys.argv[1]) if len(sys.argv) > 1 else uebersicht()
