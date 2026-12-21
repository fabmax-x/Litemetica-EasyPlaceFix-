# Invalid Move Guard 1.7.0

**Minecraft 1.21.11 mit Fabric und Java 21** · [JAR herunterladen](https://github.com/fabmax-x/Litemetica-EasyPlaceFix-/blob/mc-1.21.11/dist/invalid-move-guard-1.7.0%2Bmc1.21.11.jar?raw=true) · [Quellcode und Anleitung](https://github.com/fabmax-x/Litemetica-EasyPlaceFix-/tree/mc-1.21.11)

## Minecraft 26.3

Client-Mod für Minecraft 26.3, Fabric Loader ab 0.20.1, Fabric API und Java 25. Im Mods-Ordner darf nur eine Version von Invalid Move Guard aktiv sein. Die Datei für den Client heißt `invalid-move-guard-1.7.0+mc26.3.jar`.

Der Guard prüft ausgehende Bewegungen pro Verbindung. Er verwirft nicht endliche Koordinaten und Winkel sowie eine zweite Position zwischen zwei `client_tick_end`-Paketen. Gültige reine Blick- und Statuspakete, Klicks und Teleportbestätigungen bleiben erhalten. Die Geschwindigkeitsänderung nach Teleports und die 99-Block-Grenze aus 1.1.0 entfallen.

## EasyPlaceFixPlus

Für Server in `config/invalidmoveguard-pose-ahead.txt` nutzt EasyPlaceFixPlus die eigene Option „Aim one tick ahead“. Bei Blöcken wie Kolben plant das Add-on die Ausrichtung vor dem Platzieren. Mit aktivierter Haltefunktion die rechte Maustaste kurz gedrückt halten. Die gespeicherten EasyPlace-Einstellungen bleiben unverändert. Eine vom Spieler selbst eingeschaltete Option „Never turn the player“ hat weiterhin Vorrang.

Pro Zeile steht eine Serveradresse, optional mit Port. Ohne Port gilt 25565. Zeilen mit # am Anfang werden ignoriert. Die Liste wird beim Beitritt neu gelesen. Ohne Eintrag gelten die normalen Einstellungen des Add-ons. Die alte Datei `invalidmoveguard-no-turn.txt` aus 1.2.0 hat keine Wirkung mehr.

### Kolben und klebrige Kolben

Bei waagerechten Kolben verwendet 1.7.0 die aktuelle Blickrichtung direkt, wenn sie zum Bauplan passt und die gesendete Ausrichtung an zwei aufeinanderfolgenden Tickenden eindeutig dieselbe Kolbenrichtung ergibt. So kann man beim Bauen einer Reihe die Maus bewegen, ohne für jeden Kolben erneut auf eine Drehung zu warten. An den Winkelgrenzen, bei noch laufenden Drehungen und bei senkrechten Kolben bleibt die bisherige Warteprüfung aktiv.

Ist das Zielfeld leer, bevorzugt EasyPlace die sichtbare Seitenfläche eines bereits gesetzten Nachbarkolbens in derselben Reihe, wenn sie in Reichweite ist. Ist keine solche Fläche verfügbar, bleibt die normale Auswahl des Add-ons erhalten. Die Reichweite bleibt unverändert.

Auf den eingetragenen Servern wartet EasyPlaceFixPlus nach einer geplanten Drehung für Kolben mindestens 100 ms. Beim automatischen Platzieren vergleicht der Guard die Richtung im Bauplan mit der Vorschau von Minecraft und der zuletzt gesendeten Blickrichtung. Seit 1.6.0 muss die gesendete Ausrichtung an zwei aufeinanderfolgenden Tickenden mit dem Plan übereinstimmen. Eine Positions- oder Blickkorrektur des Servers macht die vorherige Ausrichtung sofort ungültig.

Bei einer Abweichung hält der Guard den Klick zurück. Der nächste reguläre Bewegungsschritt kann die Ausrichtung aktualisieren. Die eingestellte Klickpause beginnt erst, wenn der Guard den Platzierungsversuch an Minecraft weitergibt. Mit aktivierter Haltefunktion die rechte Maustaste kurz weiter gedrückt halten.

Der Client kennt die zuletzt gesendete Blickrichtung. Welche Richtung der Server beim Platzieren tatsächlich verwendet, kann er nicht garantieren. Bereits gesetzte Kolben bleiben unverändert. Falsch ausgerichtete Kolben einmal abbauen und neu setzen.

## Diagnose

Beim Verbindungsende schreibt `InvalidMoveGuard` Zähler und eine kurze Paketfolge in `logs/latest.log`. P steht für Position, B für Position mit Drehung, R für Drehung, S für Status, U für Blockinteraktion, T für Teleportbestätigung, C für Konfigurationsabschluss und | für Tickende. D markiert verworfene doppelte Positionen, ! ungültige Zahlenwerte. Der Guard protokolliert weder Koordinaten noch Chattexte. Die Meldung allein verrät nicht, welche Prüfung auf einem fremden Server ausgelöst hat.

## Bauen und testen

Für den Build wird ein JDK 25 benötigt. Der Gradle-Wrapper liegt im Repository. Unter Windows startet man den Build im Projektverzeichnis mit PowerShell.

```powershell
.\gradlew.bat build
```

Unter Linux und macOS lautet der Befehl `./gradlew build`. Die fertige Mod liegt in `build/libs/invalid-move-guard-1.7.0+mc26.3.jar`. Der Build führt auch den Fabric-Test mit der gebauten JAR und lokalen Netty-Kanälen aus.

### Optionaler Test mit EasyPlaceFixPlus

Der Kompatibilitätstest prüft in einer simulierten Welt normale und klebrige Kolben in allen sechs Richtungen, auch bei laufender Mausbewegung. Dazu kommen 56 waagerechte Ziele, sichtbare und verdeckte Nachbarflächen, Reichweite, eine Reihe mit zwölf Zielen, die Wiederholung nach einem zurückgehaltenen Klick, überlappende Serverkorrekturen, die Wiederherstellung der Kamera, manuelles Platzieren und der Serverwechsel.

Für diesen Test müssen EasyPlaceFixPlus 1.0.23+26.3, Litematica 0.29.2 und MaLiLib 0.30.3 im angegebenen Ordner liegen. Fabric API 0.170.0+26.3 wird verwendet, falls vorhanden. Der Test verbindet sich mit keinem Server.

```powershell
.\gradlew.bat build '-PcompatMods=C:\Pfad\zum\mods'
```
