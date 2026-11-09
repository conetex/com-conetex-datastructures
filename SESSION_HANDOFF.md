# Session Handoff: Concurrent AVL Tree Refactoring

**Stand:** 2026-11-09  
**Branch:** `noReadLocksDrefactor`  
**Projekt:** `com-conetex-datastructures`  
**Primärdatei:** `src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java`  
**Thema:** Thema 1, verhaltensbewahrendes Refactoring und Lesbarkeit  
**Fortschritt:** ungefähr 95 Prozent

## 1. Aktueller Commit-Stand

Aktueller erwarteter HEAD:

```text
983927e704a5c1126413966c7378958bca4ad5a4
Test AVL insert exception propagation
```

Der Branch besitzt aktuell noch keinen konfigurierten Upstream.

## 2. Erledigte Refactorings

### Historischer und unbenutzter Code

Entfernt beziehungsweise bereinigt wurden unter anderem:

- falsche historische Klassendokumentation
- alte Benchmark-Ausgaben in Kommentaren
- auskommentierte alte Repair- und Rotationsimplementierungen
- `rotationLock`
- unbenutzte `insertedAsSibling`-Variablen
- `rebalanceRepairWithWriteLocksImplOrg(...)`
- `insertWithWriteLocksRecursiveNoHH(...)`
- `insertWithWriteLocksRecursiveOrg(...)`
- `insertWithWriteLocksRecursiveNewNoOrderErrors(...)`
- `insertWithWriteLocksLoop(...)`
- unbenutzte Repair-Locals und ungenutzte Statuszuweisungen

### Aktiver Insert-Pfad

Erledigt:

- `insertWithWriteLocksRecursiveNew(...)` wurde zu `insertRecursivelyWithWriteLocks(...)`
- `downRotateGen` wurde zu `expectedDownRotationGeneration`
- `OptimisticInsertTraversalState` wurde eingeführt
- zehn über Iterationen weitergereichte Traversalwerte wurden gekapselt
- `descendToChild(...)` wurde eingeführt
- `applyRecoveredPositionMetadata(...)` wurde eingeführt
- R1 bis R4 setzen den Recovery-Cursor direkt über `state.current`
- R5 und R6 verwenden weiterhin den Unlock-sicheren Handoff
- `child` wurde in `selectedChild` und `traversalHandoff` getrennt
- Lock-Ownership, Recovery und Cursor-Handoff wurden dokumentiert

Weitere große Extraktionen aus `insertOptimistically(...)` wurden bewusst nicht durchgeführt. Der verbleibende lineare Kontrollfluss stellt das Concurrency-Protokoll sichtbar dar.

### Repair und Rotationen

Erledigt:

- Lock-Verträge für Repair und Rotationen dokumentiert
- Richtungswerte eingeführt:

```java
REPAIR_FROM_LEFT = -1
REPAIR_DIRECTION_NONE = 0
REPAIR_FROM_RIGHT = 1
```

- Richtungsvariable zu `incomingRepairDirection` umbenannt
- aktive Rebalance-Stufen umbenannt:

```java
lockChildrenAndRebalance(...)
rebalanceWithLockedChildren(...)
```

Pointer-Reihenfolge, Lock-Reihenfolge, Höhenberechnung, `structureVersion` und `downRotationGeneration` blieben unverändert.

### Custom Node Lock

Erledigt:

- Lock-Protokoll und `structureVersion`-Parität dokumentiert
- private Lock-Zustände umbenannt:

```text
writerThreader  -> writeOwnerThread
wantUpGrade     -> waitingUpgraders
wantToWrite     -> waitingWriters
activeReaders   -> activeReadHolds
```

- `lockReadX()` wurde zu `lockRead()`

Wait-Prädikate, `notifyAll()`-Positionen, Counter-Reihenfolge, Interrupt-Behandlung, Upgrade und nicht-atomarer Downgrade blieben unverändert.

### Exception-Propagation

Der breite Catch in `AbstractTree.insert(...)` wurde entfernt:

```java
catch (Exception e) {
    System.err.println("hey!");
}
```

RuntimeExceptions werden jetzt mitsamt ursprünglichem Typ, Message und Stacktrace propagiert.

Tests wurden ergänzt:

- `runtimeExceptionFromValueFactoryIsPropagated`
- `runtimeExceptionFromValueUpdateIsPropagated`

Beide verwenden `assertSame` und prüfen den Baumzustand nach dem Fehler.

## 3. Known Issues

### KI-AVL-001

Unter hoher Concurrent-Insert-Last findet die Validierung sporadisch einen Knoten mit absolutem Balancefaktor 2.

Eigenschaften:

- nicht zuverlässig reproduzierbar
- betroffener Key wechselt
- gespeicherte und tatsächlich berechnete Höhen stimmen überein
- für Thema 1 als Known Issue akzeptiert
- spätere Analyse der Repair-Propagation vorgesehen

### KI-AVL-002

Einige Invariant-Mismatch-Zweige entsperren Knoten manuell, obwohl ein umgebendes `finally` dieselben Knoten möglicherweise erneut entsperrt.

Dieser mögliche Double-Unlock-Pfad wurde in Thema 1 nicht verändert.

### KI-AVL-003

`incomingRepairDirection` wird nur aktualisiert, wenn der vorherige Repair-Knoten:

- linkes Kind von `nextToBalance`,
- rechtes Kind von `nextToBalance`,
- oder identisch mit `nextToBalance`

ist.

Bei einer unerwarteten Beziehung kann der vorherige Richtungswert weitergetragen werden. Dieses Verhalten wurde unverändert beibehalten.

## 4. Aktueller Teststand

Wiederholt erfolgreich:

- Maven Compile
- `AvlTreeTest`, aktuell 11 Tests
- gezielte `AvlTreeConcurrencyInsertTest`-Methoden:
  - `b_concurrentMapInsertKeepsAllKeys`
  - `bc_concurrentMapSizeInvariants`
  - `a0_concurrentMapInsertSharedQueueHighParallelFast1`
- kleine Rotationstests:
  - `smallExample1`
  - `smallExample2`

Die vollständige, ungefähr zehnminütige Testauswahl wurde nicht nach jedem Refactoring-Schritt ausgeführt.

## 5. Temporärer Benchmark-Harness

Diese Datei ist absichtlich unversioniert:

```text
src/test/java/org/conetex/runtime/instrument/collection/test/Topic1TraversalStateBenchmarkTest.java
```

Nicht committen. Nach Abschluss der Performanceuntersuchung löschen.

Benchmarkbereich:

```text
D:\avl-topic1-bench
```

Worktrees:

```text
D:\avl-topic1-bench\wt-baseline
D:\avl-topic1-bench\wt-holder
D:\avl-topic1-bench\wt-current
```

Gemeinsames Maven-Repository:

```text
D:\avl-topic1-bench\shared-m2
```

Berichte und Logs:

```text
D:\avl-topic1-bench\logs
```

## 6. Benchmarkrevisionen

Baseline vor State-Holder:

```text
ee3c621e0e183ff3561cf2f158277d7b971c055a
Clarify active AVL insert implementation
```

Einführung des State-Holders:

```text
8ffa68df2e96ecac5f13ec0050a8b7a655dc9974
Encapsulate optimistic insert traversal state
```

Aktueller Thema-1-Stand:

```text
983927e704a5c1126413966c7378958bca4ad5a4
Test AVL insert exception propagation
```

## 7. Ergebnis des bisherigen 2M-Performancevergleichs

Durchgeführt wurden:

- drei Revisionen
- sechs Prozesse je Revision
- vier Szenarien je Prozess
- 2.000.000 Messoperationen
- 500.000 Warm-up-Operationen pro JVM
- 72 gültige Messzeilen
- keine Invariant-Fehler
- keine Timeouts
- keine RuntimeExceptions
- kein KI-AVL-001

Bericht:

```text
D:\avl-topic1-bench\logs\measurement-report.md
```

Wichtigste Medianergebnisse:

| Szenario | Holder vs. Baseline | Current vs. Baseline |
|---|---:|---:|
| S1 Single, Low Contention | -2,45 % | -0,58 % |
| S2 Parallel, Low Contention | -2,29 % | -4,55 % |
| S3 Parallel, High Contention | -27,21 % | -57,88 % |
| S4 Parallel, Prefilled | +1,89 % | +9,70 % |

S3 ist auffällig. Current zeigte zugleich starke Positions- und Laufzeitvarianz. Das Ergebnis ist noch keine ausreichende Grundlage für eine Produktionscodeänderung.

## 8. Nächster Arbeitsschritt

Manuelle fokussierte Bestätigung mit:

```text
S3_PARALLEL_HIGH_CONTENTION
S4_PARALLEL_HIGH_CONTENTION_PREFILLED
```

Der temporäre Harness benötigt zuvor die optionale Property:

```text
topic1.scenarios
```

Verhalten:

- fehlt oder leer: alle Szenarien
- kommaseparierte Enum-Namen
- unbekannte Namen ablehnen
- Duplikate ablehnen
- angegebene Reihenfolge beibehalten

Bestätigungseinstellungen:

```text
topic1.operations=4000000
topic1.warmupOperations=1000000
topic1.warmupIterations=1
topic1.measurementIterations=1
topic1.baseSeed=12345
topic1.scenarios=S3_PARALLEL_HIGH_CONTENTION,S4_PARALLEL_HIGH_CONTENTION_PREFILLED
```

Es soll erneut die bereits verwendete balancierte Reihenfolge mit sechs Prozessen pro Revision ausgeführt werden.

Zu beantworten:

1. Bleibt Holder in S3 gegenüber Baseline deutlich langsamer?
2. Bleibt S4 neutral oder schneller?
3. Bleibt Current in S3 deutlich langsamer als Holder?
4. Bleibt die starke Positionsabhängigkeit von Current bestehen?
5. Ist das Ergebnis stabil genug für eine JIT- oder Escape-Analysis?

Bewertung:

- innerhalb +/-3 %: kein materieller Unterschied
- -3 % bis -7 %: grenzwertig
- <= -7 %: möglicher materieller Rückgang
- hohe Varianz oder starke Positionsabhängigkeit: nicht eindeutig

## 9. Danach verbleibend

Nach der fokussierten Performancebestätigung:

1. Performanceentscheidung treffen
2. Commit-Reihe abschließend reviewen
3. begrenzten Meilenstein-Korrektheitslauf durchführen
4. temporären Benchmark-Harness löschen
5. Benchmarkberichte erhalten
6. Working Tree prüfen
7. Thema 1 schließen
8. KI-AVL-001 bis KI-AVL-003 an spätere Correctness-Themen übergeben

## 10. Nicht committen

Diese lokalen Artefakte nicht mit `git add .` aufnehmen:

```text
do_not_lock_on_balance___.patch
local-repository/
src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java.cleanup-backup
src/test/java/org/conetex/runtime/instrument/collection/test/Topic1TraversalStateBenchmarkTest.java
```

Auch das ungewöhnliche Link-Artefakt, dessen Name mit

```text
ed AVL tree code
```

beginnt, nicht committen oder löschen.

## 11. Sessionstart

Beim Fortsetzen zuerst:

```powershell
git status --short --branch
git log --oneline --decorate -15
git rev-parse HEAD
```

Danach lesen:

```text
SESSION_HANDOFF.md
D:\avl-topic1-bench\logs\measurement-report.md
```

Die bereits abgeschlossenen Refactoring-Schritte nicht wiederholen.
