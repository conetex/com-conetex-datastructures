# FOLLOWUP nach 011-optimize

> Sinnvolle nächste Schritte für das Gesamtprojekt, nach Priorität gruppiert. Übergabe des Merges: [`HANDOFF.md`](HANDOFF.md).

## 1. Messung und Absicherung (zeitnah)

1. **End-to-End-Benchmark** `86032bb` gegen `main` nach dem Merge, mit Duplikaten.
   - Bisher gibt es nur paarweise Vergleiche; der Gesamtgewinn ist geschätzt (O3: +23–28 %).
   ```powershell
   .\benchmark-commits\run.ps1 -Commits 86032bb,main,86032bb,main `
       -Scenarios .\benchmark-commits\scenarios\single-create.properties,.\benchmark-commits\scenarios\parallel-create.properties,.\benchmark-commits\scenarios\parallel-replace.properties,.\benchmark-commits\scenarios\parallel-atomic-update.properties
   ```
   - Gemäß Projektkonvention den vollen Hash statt `main` eintragen.
2. **Phase-0-Metriken auf dem neuen Stand wiederholen.** Die Instrumentierung von `analysis/010b-phase0-metrics` auf einen temporären Branch übertragen. Erwartungen:
   - etwa 3 statt 6 Repair-Iterationen je erzeugtem Knoten;
   - Lock-only-Bumps nahe 0 %;
   - weniger verworfene ungerade Anker.
   
   Das belegt die Zielerreichung zahlenmäßig, statt sie nur aus dem Durchsatz abzuleiten.
3. **Volle Suite `mvn test` auf `main`** nach dem Merge.

## 2. Repair-Pfad

1. **Kosten pro Iteration** sind jetzt der größte verbleibende Hebel. Jede Iteration nimmt 2 Monitore und 2 Stable-Locks; der markierte Pfad bis zu 6 weitere. Ideen, jeweils mit eigener I4-Analyse:
   - Monitor und Ownership zusammenlegen;
   - Fast Path günstiger machen.
2. **Äußere `synchronized`-Blöcke neu bewerten.** Sie waren ein gemessener Workaround gegen den teuren `wait`/`notifyAll`-Pfad. Nach V2 (kürzere Fenster) und O3 (weniger Iterationen) erneut messen, ob sie noch nötig sind; Langfristziel in `locking-protocol.md`.
3. **KI007:**
   - die bedingte Parent-Akquisition in `repairLocalIterationWithParentMonitor` unbedingt machen, damit Re-Entrancy fail-fast scheitert und keine fremde Ownership freigibt;
   - den ValueFactory-Vertrag (kurz, nicht blockierend, kein Zugriff auf denselben Baum) im Javadoc dokumentieren.
4. **O4 und O5 aus `optimize.md` bewerten** (nicht umgesetzt):
   - O4: nach einer Rotation nur P unter Lock prüfen, die ungesperrten Prüfungen von C und L entfernen;
   - O5: Höhenkorrektur ohne Kind-Locks.
5. **Produktions-Diagnosen ersetzen:** `System.err.println` („not locked“, „this does not happen“, „this can not happen …“) durch Assertions oder Exceptions ersetzen (offen seit Branch 002).

## 3. Traversierung und Versionen

1. **Phase 2 (T1–T4)** ist zurückgestellt:
   - T1/T2: Validierung über `downRotationGeneration` statt Parent-Version und Kante;
   - T3: `cmp == 0` zuerst;
   - T4: ungerade Anker abwarten statt verwerfen, `rootroot` als immer gültiger Anker.
   
   Laut Phase 0 kein Durchsatzhebel, aber eine deutliche Vereinfachung von `insertOptimistically`, weil `expectedParent`, `expectedParentVersion` und `expectedLeft` entfallen. Vorher klären, ob Deletion kommt (KI005), denn T3 setzt Insert-only voraus.
2. **Umbenennung** `downRotationGeneration` → z. B. `rangeShrinkGeneration`: Das schwere Kind einer Doppelrotation rutscht nicht nach unten, sein Bereich schrumpft aber.
3. **`lockStructureWrite()`** hat keinen Produktionsaufrufer mehr: aus der öffentlichen API entfernen oder in den Test-Support verschieben (`RotationStressTreeSupport` nutzt es).

## 4. Tests

1. **Tests mit vorab kaputten Startbäumen** (KI006) auf gültige Startbäume mit ausstehenden Änderungen umschreiben, oder den Heil-Vertrag ausdrücklich als Testmodus belassen.
2. **`AvlTreeConcurrencyRotationAnalyse`** (nicht in der Standard-Suite) heilt `skipRepair`-Bäume, nutzt den konservativen Modus aber noch nicht.
3. **Deterministische Tests für die Lecks L3–L5:** Bisher abgedeckt sind L1, L2, der frühe Abbruch und die Rotationszahl.
4. **Hook-Signaturen** enthalten noch `incomingRepairDirection` (nur testseitig rekonstruiert): bereinigen. Für Hook-Timeouts das `HookObserver`-Muster aus den KI001-Notizen nutzen.

## 5. Funktionsumfang und Architektur

1. **Deletion (KI005)** braucht:
   - ein eigenes Terminierungsargument (Höhen schrumpfen, mehrere Rotationen je Operation);
   - einen „removed“-Zustand;
   - eine Neuprüfung von I2 und I4.
2. **Option B** (kritisches Segment nach Knuth, höchstens eine Rotation per Konstruktion): nur als Forschungsprototyp (`AvlTree2mfr3`), falls Deletion oder neue Messungen es nahelegen.
3. **`RootRoot` → `RootAnchor`** (siehe ADR „Centralize AVL validation …“, Status Proposed).
4. **Validierungs-ADR** (Status Proposed) abschließen oder aktualisieren.

## 6. Benchmarks

1. **KI004:** Ursachen der Regime von `parallel-create` untersuchen. Kleine Effekte (< 5 %) waren in 011 durchweg inkonklusiv.
2. **`parallel-atomic-update`** kalibrieren (bisher nicht kalibriert).
3. **Abstand zu `ConcurrentSkipListMap`** neu messen. Ursprüngliches Projektziel: die Lücke bei überwiegend neuen Schlüsseln verkleinern.

## 7. Aufräumen

1. **Branches** nach dem Merge:
   - `010-get-synchronized-again` und `010b-tryout-optimize` löschen;
   - `analysis/010b-phase0-metrics` als Referenz behalten oder als Patch archivieren;
   - `noReadLocksDrefactor3b-KI001-fixCoSol61` prüfen.
2. **Fremde Index-Einträge** `skills/*.zip` (Status `AD`) klären.
3. **`session_handoff.md`** enthält Arbeitsregeln, Pfade und den Startprompt der Umsetzungssitzung. Sie ist historisch und nicht mehr verbindlich; gültig sind `HANDOFF.md` und dieses Dokument.
