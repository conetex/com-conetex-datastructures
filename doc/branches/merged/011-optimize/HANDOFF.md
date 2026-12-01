# Übergabe: Merge `010b-tryout-optimize` → `main` (011-optimize)

> Arbeitsdokumente dieses Branches: [`optimize.md`](optimize.md) (Plan), [`optimize-docu.md`](optimize-docu.md) (Ist-Analyse), [`phase0-baseline.md`](phase0-baseline.md) (Messung), [`session_handoff.md`](session_handoff.md) (Arbeitsanweisung und Ergebnisprotokoll der Umsetzung). Offene Punkte: [`FOLLOWUP.md`](FOLLOWUP.md).

## 1. Merge

- **Quelle und Ziel:** Quelle ist `010b-tryout-optimize`, Ziel `main`; Merge-Basis ist `1719c77`.
  - `main` hat sich seitdem nicht bewegt, und der Projektverlauf ist linear.
  - Deshalb Fast-Forward: `git switch main` und `git merge --ff-only 010b-tryout-optimize`.
- **Enthält auch `86032bb`** (Branch `010-get-synchronized-again`): 17 `synchronized`-Blöcke um Nachfahren-Locks im Repair-Pfad. Der Benchmark dazu liegt unter [`../010-get-synchronized-again/`](../010-get-synchronized-again/).
- **Nicht mergen:** `analysis/010b-phase0-metrics` (Zähler-Instrumentierung für Phase 0).
- **Fremde Index-Einträge:** Im Index liegen Einträge, die nicht committet werden dürfen (`skills/*.zip`, Status `AD`). Sie betreffen den Merge nicht.

## 2. Änderungen durch den Merge

### Produktion (`AvlTree2mfr2.java`)

| Commit | Kürzel | Änderung |
|---|---|---|
| `4782200` | O1 | Lecks L1/L2 geschlossen: Repair startet bei jeder Höhenänderung des Publikationsziels, auch beim zweiten Kind. Beim Abstieg bleibt `current.height` absichtlich veraltet. |
| `c4e88bb` | O3 | Früher Repair-Abbruch am ersten konsistenten, unveränderten Vorfahren, wenn `changed ∧ ascended ∧ ¬deferred`. `LocalRepairResult` erhält `consistentUnchanged` und `obligationDeferred`; neuer Hook `earlyRepairExitAllowed()`. |
| `0479b74` | O2b | Der Publikations-Repair startet am Publikationsziel statt am neuen Blatt. |
| `ba6896d` | V1 | Publikation unter versionsstiller Ownership; die ValueFactory läuft außerhalb des ungeraden Fensters; markiert wird nur das Schreiben des Kindzeigers. |
| `d806fa0` | V2 | Repair-Lock-Set versionsstill (`lockStructureStable`); markiert werden nur die Rotationsknoten, direkt um `rotate*Locked`. |
| `a13c4ad` | V3 | Parent und Current werden erst in den Rotationszweigen markiert; Höhenkorrektur und Abstieg markieren nicht mehr. |
| `8c9e255`, `675a9d1` | V5 | Invariante I2 dokumentiert; neue Methode `isStructureMarkedByCurrentThread()`; Testknoten prüfen die Markierungen vor jeder Rotation und Publikation. |
| `47d6413`, `2eb2d05` | – | Wording: „structure-owned“, Exception-Text |

API-Änderungen:

- neu `public Node.isStructureMarkedByCurrentThread()`;
- neu `protected Node.earlyRepairExitAllowed()`;
- `LocalRepairResult` (protected record) hat zwei zusätzliche Komponenten;
- `lockStructureWrite()` hat keinen Produktionsaufrufer mehr, nur noch Test-Support.

### Tests

- **`AvlTreeConcurrentInsertRotationInterleavingTest`**, neue Tests:
  - `secondChildPublicationWithRaisedSiblingHeightStartsRepair`
  - `descentLeavesStaleCurrentHeightForRevisit`
  - `repairStopsAtAbsorbingParentOfTarget`
  - `sequentialInsertsUseAtMostOneRotationPerRepair`
  - `valueFactoryDoesNotBlockTraversalThroughTarget`
- **`InstrumentedAvlTreeSupport`:**
  - neuer Schalter `setConservativeRepair(boolean)`;
  - `TestNode` und `TestRootRoot` überschreiben `earlyRepairExitAllowed()` und prüfen I2;
  - das Höhenverhalten im `skipRepair`-Modus bleibt erhalten.
- **Konservativer Modus** ([KI006](../../../KIs/KI006-early-exit-repair-does-not-heal-pre-broken-trees.md)): genutzt von drei Interleaving-Tests mit vorab kaputten Startbäumen und von `AvlTreeConcurrencyInsertWithRotationStressTest`.

### Dokumentation

- **`doc/architecture`:** `architecture.md`, `locking-at-insert-path.md`, `locking-protocol.md`, `optimistic-traversal.md`, `repair-convergence.md`, `value-semantics.md` und `locking-interleavings.puml` beschreiben jetzt I2, I4, die Laufbedingungen und den Repair-Start am Ziel. `tree-structure.md` war bereits aktuell.
- **`doc/KIs`:**
  - [KI003](../../../KIs/solved/KI003-local-stability-is-not-repair-termination-proof.md) gelöst und nach `solved/` verschoben;
  - neu [KI006](../../../KIs/KI006-early-exit-repair-does-not-heal-pre-broken-trees.md) (kein Heilen vorab kaputter Bäume) und [KI007](../../../KIs/KI007-value-factory-runs-under-structure-ownership.md) (ValueFactory unter Structure-Ownership);
  - Nachträge in KI001, KI004 und KI005.
- **`doc/ADRs`:** neu [ADR-early-repair-termination](../../../ADRs/ADR003-early-repair-termination.md) und [ADR-structural-marking-only-for-pointer-writes](../../../ADRs/ADR002-structural-marking-only-for-pointer-writes.md).
- **Dieser Ordner:** Arbeitsdokumente sowie sechs Benchmark-Läufe (`20261201-*`).

## 3. Verifikation

- **Merge-Gate auf der Branch-Spitze (2026-12-01):** `AvlTreeConcurrentInsertRotationInterleavingTest` und `AvlTreeConcurrencyInsertTest` grün, 52/52.
- **Frühere Läufe:** `a1_concurrentMapInsertSharedQueueHighParallelFastMulti3` 100× grün nach V1, V2, V3 und auf `675a9d1`. Die volle Suite `mvn test` lief auf `675a9d1` grün (Nutzer). Danach folgten nur Kommentare, ein Exception-Text und Doku.

**Benchmarks** (paarweise; mindestrelevanter Effekt 5 %):

| Lauf | Vergleich | `single-create` | `parallel-create` | Bewertung |
|---|---|---|---|---|
| `20261201-213556` | O1 gegen `6d41390` | +0,2 % / +1,7 % | +0,4 % / +2,3 % | neutral |
| `20261201-121818` | O3 gegen O1 | **+22,8 %** (CI 21,9–23,8) | **+28,2 %** (CI 25,7–30,6) | signifikant |
| `20261201-131824` | O2b gegen O1 | +32,8 % (noisy) | +29,3 % (noisy) | kein belegter Zusatznutzen gegenüber O3 |
| `20261201-144527` | V1 gegen O2b | +0,1 % / −2,1 % | −1,1 % / −0,3 % | equivalent |
| `20261201-171218` | V2 gegen V1 | +0,5 % / +0,9 % | −1,3 % / −2,5 % | equivalent / inkonklusiv |
| `20261201-201045` | V3 gegen V2 | +5,2 % / +3,4 % | +0,4 % / +0,2 % | inkonklusiv / equivalent |

- `parallel-replace` und `parallel-atomic-update` blieben im O3-Lauf inkonklusiv (+3,7 % / +3,9 %).
- Ein direkter End-to-End-Vergleich `86032bb` gegen die Branch-Spitze fehlt noch ([FOLLOWUP](FOLLOWUP.md), Punkt 1.1).

## 4. Wurde ein Stack eingeführt? Nein.

- `rebalanceRepairWithWriteLocksImpl` verwaltet die Abbruchbedingung mit vier lokalen `boolean`-Variablen: `earlyExit`, `changed`, `ascended`, `deferred` (`AvlTree2mfr2.java`, ab ca. Zeile 403).
- Das einzige `stack`-Feld der Klasse gehört zum bereits vorher vorhandenen `ReverseNodeIterator` (`LinkedListEntry`) und hat mit dem Repair nichts zu tun.
- Offene Pflichten eines Laufs liegen immer auf dem Vorfahrenpfad des Cursors, den die `parent`-Referenzen bereits abbilden. Eine zurückgestellte Pflicht schaltet den Rest des Laufs auf das frühere Verhalten (Aufstieg bis zur Wurzel); das ist selten (3–7 Abstiege je 4 M Inserts).

## 5. Einschätzung der Zielerreichung

| Ziel | Ergebnis | Einschätzung |
|---|---|---|
| 1 Root-Retry vermeiden | Laut Phase 0 höchstens 0,02 Root-Neustarts je 1000 Inserts, also kein relevantes Problem. V1–V3 verkürzen die ungeraden Fenster und verringern damit verworfene Anker indirekt. Ungerade Anker akzeptieren und `rootroot` als Anker (T4) ist nicht umgesetzt; nach den Änderungen nicht nachgemessen. | Problem war nicht relevant; nur indirekt adressiert |
| 2 Strukturversion | Die Version ist nur noch beim Schreiben von Kindzeigern ungerade (I2), abgesichert durch Test-Hooks. Die 62,8 % Lock-only-Bumps entfallen konstruktiv; Durchsatz neutral, wie vorhergesagt. | vollständig erreicht |
| 3 Retries ohne Strukturänderung | Die Ursache (Lock-only-Bumps) entfällt. Die Validierung nutzt weiterhin die Parent-Version (T1–T3 nicht umgesetzt); das Volumen war schon vorher vernachlässigbar. | weitgehend erreicht |
| 4 Repair früh abbrechen | Stopp am ersten unveränderten Vorfahren, Start am Ziel. Sequentiell höchstens eine Rotation pro Repair, per Test belegt. Unter Interferenz konservativ bis zur Wurzel (selten). `single-create` +22,8 %, `parallel-create` +28,2 %. | erreicht; Hauptgewinn |
| 5 Retries bei irrelevanter Änderung | Weniger irrelevante Invalidierungen durch I2. Die exakte Bereichsregel (Generation statt Parent-Version und Kante, T1/T2) ist nicht umgesetzt; Volumen höchstens 0,0003 je Insert. | teilweise; bewusst zurückgestellt |

**Gesamturteil:**

- **Gelöst:** Der messbare Engpass – die Länge des Repair-Pfads – ist behoben. Das bringt rund 23–28 % Durchsatz bei erzeugenden Lasten. Das Korrektheitsmodell ist explizit und testgesichert: I2, I4 und die Laufbedingungen.
- **Bewusst zurückgestellt:** Die Insert-Retry-Ziele (1, 3, 5) erwiesen sich in der Messung als Nicht-Probleme und wurden nur dort umgesetzt, wo es billig war. Das ist eine Entscheidung, keine Lücke.
- **Restrisiken:**
  - künftige Schreiber, insbesondere Deletion, müssen I2 und I4 einhalten (KI005);
  - Repair heilt keine vorab kaputten Bäume (KI006);
  - der ValueFactory-Vertrag ist nicht dokumentiert (KI007).

## 6. Merge-Ablauf

```powershell
git switch main
git merge --ff-only 010b-tryout-optimize
mvn test    # empfohlen: volle Suite auf main
```

Danach die Punkte aus [`FOLLOWUP.md`](FOLLOWUP.md), zuerst den End-to-End-Benchmark.
