# Session-Handoff: Concurrent AVL ohne Read-Lock

Stand: 2026-10-24  
Repository: `com-conetex-datastructures`  
Branch-HEAD: `2754f2b` (`no read locks 1`, 2026-10-23 19:36:12 +0200)

## 1. Aktueller Workspace-Stand

Noch **nicht committed**:

```text
 M src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java
?? src/main/java/org/conetex/runtime/instrument/collection/AvlTree2mfr2.java.cleanup-backup
```

Diff der Produktionsdatei gegenüber `HEAD`:

```text
AvlTree2mfr2.java | 66 Zeilen geändert: 53 hinzugefügt, 13 entfernt
```

`AvlTree2mfr2.java.cleanup-backup` existierte bereits und wurde nicht verändert.

Die temporären Harness-Dateien liegen unter `target` und sind nicht versioniert:

- `target/ValueUpdateHarness.java`
- `target/value-update-harness/`

## 2. Ziel und Architekturentscheidung

Ausgangspunkt war ein Concurrent AVL Tree mit per Node selbst implementiertem Read-/Write-Lock auf Basis von:

- `synchronized (nodeLock)`
- `wait()` / `notifyAll()`
- Writer-/Upgrader-Präferenz
- Hand-over-hand Read-Locks beim Insert
- Write-Locks bei Child-Publikation, Rebalance und Rotation

Die selbstgebaute Read-Lock-Variante war etwa 30–50 % langsamer als die frühere `ReentrantReadWriteLock`-Variante und benötigte eine `IdentityHashMap<Thread, Integer>` für Reader-Holds.

Deshalb wurde ein neuer Insert-Pfad implementiert:

- Traversierung ohne Read-Locks
- optimistische Validierung über `structureVersion`
- Write-Locks nur für Mutation beziehungsweise Value-Update
- bestehende Rebalance-/Rotationslogik bleibt unter Write-Locks
- alter Read-Lock-Insert bleibt vorerst als Fallback erhalten

Aktiver Standardpfad:

```text
AbstractTree.insert(...)
  -> insertOptimistically(...)
```

Fallback:

```java
AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(false);
```

Zurück zum optimistischen Pfad:

```java
AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(true);
```

## 3. Optimistische Versionierung

Jeder `Node` besitzt:

```java
private volatile long structureVersion;
```

Semantik:

- gerade Version: optimistisch lesbarer, stabiler Zustand
- ungerade Version: strukturell relevanter Writer aktiv
- äußerster struktureller Write-Lock: gerade → ungerade
- letzter Unlock: ungerade → nächste gerade Version

Ein Reader liest die Version vor und nach seinem Snapshot. Dadurch erkennt er sowohl einen aktiven Writer als auch einen Writer, der vollständig zwischen beiden Prüfungen gelaufen ist. Ein einzelnes `volatile boolean isWriteLocked` hätte dieses ABA-/TOCTOU-Problem nicht gelöst.

Die optimistische Traversierung validiert:

- Root-Version
- Version des aktuellen Nodes
- erwartete Parent-Version
- exakte linke beziehungsweise rechte Parent-Child-Kante
- `child.parent == expectedParent`
- alle Annahmen erneut nach Erwerb des Write-Locks

Vor Mutation wird immer exklusiv gesperrt und erneut validiert.

## 4. Wichtiger gefundener Fehler und Fix

Der erste optimistische Entwurf validierte nur die Version des aktuellen Nodes. `AvlTreeConcurrencyInsertTest#b_concurrentMapInsertKeepsAllKeys` fand daraufhin einen echten Sortierfehler und einen fehlenden Key.

Fix:

- beim Abstieg wird `expectedParentVersion` mitgeführt
- außerdem `expectedLeft`, also die exakte erwartete Kante
- Parent-Version und Kante werden vor dem Abstieg und nach Write-Lock-Erwerb geprüft

Danach liefen die relevanten Insert-Tests wiederholt erfolgreich.

## 5. Aktuell uncommittete Retry-Diagnostik

Die generischen Backoff-Aufrufe im optimistischen Insert wurden für VisualVM in vier Kategorien getrennt. Alle delegieren unverändert an `Node.retryBackoff(retryCount)`:

- `retryRootBusy`
  - Root-Version ist ungerade
- `retryNodeBusy`
  - aktueller Node hat ungerade Version
- `retryEdgeChanged`
  - Root-/Parent-/Current-Version oder Parent-Child-Kante änderte sich während des Snapshots
- `retryAfterWriteValidation`
  - Validierung nach Write-Lock-Erwerb schlug fehl oder ein erwartetes `null`-Kind existiert inzwischen

Die Backoff-Strategie wurde noch nicht verändert:

```java
if ((retryCount & 63) == 0) {
    Thread.yield();
}
else {
    Thread.onSpinWait();
}
```

## 6. VisualVM-Ergebnisse

Vor Aufteilung der Retry-Ursachen:

```text
Node.retryBackoff                 609.350 ms Self-Time
Thread.yield                      609.350 ms Self-Time
rebalanceRepairWithWriteLocksImpl  52.548 ms Self-Time
waitForWriteLock                    4.784 ms Self-Time
unlockWrite                         2.359 ms Self-Time
```

Viele Worker waren `RUNNABLE` (grün), nicht überwiegend blockiert.

Nach Aufteilung:

```text
Node.retryBackoff                 55.738 ms
AbstractTree.retryRootBusy        33.769 ms
AbstractTree.retryNodeBusy        21.969 ms
```

`retryEdgeChanged` und `retryAfterWriteValidation` waren extrem selten.

Interpretation:

- Hauptkosten entstehen durch Nodes mit aktivem Writer, nicht durch fehlschlagende Kanten- oder Post-Write-Validierung.
- `Thread.yield()` beziehungsweise die Retry-Strategie ist der dominante Profilpunkt.
- Write-Lock-Wartezeit und `notifyAll()` sind vergleichsweise klein.

## 7. Versuch, False Invalidations allgemein zu entfernen

Es wurde versucht, `structureVersion` vom allgemeinen Write-Lock zu entkoppeln und nur während echter `parent`-/`left`-/`right`-Mutationen ungerade zu setzen.

Dafür waren kurzzeitig explizite Strukturphasen um Insert-Publikationen und alle vier Rotationen implementiert.

Dieser breite Ansatz war **nicht korrekt**. Der Shared-Queue-Test meldete:

```text
AVL-Balance-Fehler bei Knoten 300:
Linke Höhe = 2, Rechte Höhe = 0
```

Erkenntnis:

> Ein Rebalance-Write-Lock stabilisiert nicht nur Kanten. Seine ungerade Version verhindert auch, dass parallele Inserts während laufender Höhen- und Balanceentscheidungen durch denselben Bereich traversieren.

Der breite Rotations-/Strukturphasen-Umbau wurde vollständig zurückgenommen. Die Rotationimplementierungen entsprechen wieder dem Stand vor diesem Versuch.

Eine allgemeine Entfernung dieser Invalidierungen benötigt ein stärkeres Protokoll, beispielsweise separate Balance-/Repair-Epochen oder Reservierungen. Nur Kantenänderungen zu versionieren reicht nicht.

## 8. Sichere, aktuell uncommittete Teiloptimierung

Reine Value-Updates verändern weder Struktur noch Balance. Deshalb gibt es jetzt zwei exklusive Lock-Modi:

### Normaler `lockWrite()`

- exklusiv
- markiert `structureVersion` ungerade
- für Insert, Rebalance und Rotation

### Neuer `lockValueWrite()`

- ebenfalls exklusiv
- verändert `structureVersion` nicht
- ausschließlich im optimistischen `cmp == 0`-Pfad
- andere Inserts dürfen während eines Value-Updates optimistisch durch den Node traversieren
- zwei Updates desselben Nodes bleiben serialisiert

Dafür existiert:

```java
private boolean writeLockMarksStructure;
```

Reentranzfälle sind berücksichtigt:

- Value → Value: keine Versionsänderung
- Structural → Value: Version bleibt ungerade
- Value → Structural: Promotion; Version wird ungerade
- letzter Unlock erhöht die Version nur bei strukturellem Writer

Die Post-Lock-Validierung bei `cmp == 0` erwartet deshalb:

```text
current.structureVersion == currentVersion
```

Bei Child-Publikation bleibt es bei:

```text
current.structureVersion == currentVersion + 1
```

## 9. Testergebnisse

Nur Insert-Tests wurden verwendet; die sehr langen Rotationstests ausdrücklich nicht.

Erfolgreich gelaufen:

- `sequentialRoundRobinInsertKeepsAllKeysFast`
- `b_concurrentMapInsertKeepsAllKeys`, mehrfach
- `bb_concurrentMapInsertNeverUpdatesUniqueKeys`
- `concurrentMapInsertWithSlowValueFactoryKeepsAllKeysAndNeverUpdates`
- `a0_concurrentMapInsertSharedQueueHighParallelFast2`, mehrfach

Temporärer Same-Key-Harness:

- 32 Threads
- 20.000 Updates pro Thread
- insgesamt 640.000 Updates auf denselben Key
- exaktes Ergebnis:

```text
Value update harness passed: 640000
```

Finaler Stand kompiliert erfolgreich mit:

```powershell
& 'C:\DEV\maven-coba-3.9.9-distributable\maven-3.9.9\bin\mvn.cmd' -q -DskipTests compile
```

IDE-Diagnostik enthält zahlreiche bestehende Warnungen, aber keine neuen Compilefehler.

## 10. Performance-Ergebnisse des optimistischen Inserts

Benchmark gegen `ConcurrentSkipListMap`, 4.000.000 Operationen, ohne Debugger ebenfalls bestätigt.

Beispiele:

```text
Heavy update, 64 Threads, hohe Kollision:
CSLM 2.157 ms | AVL 1.168 ms

Heavy update, 24 Threads, große Keyrange:
CSLM 7.707 ms | AVL 2.950 ms

Heavy create, 64 Threads, große Keyrange:
CSLM 2.719 ms | AVL 11.527 ms
```

Ergebnis:

- Updates sind teilweise deutlich schneller als `ConcurrentSkipListMap`.
- Create-lastige Szenarien bleiben wegen Insert, Höhenreparatur, Write-Locks und Rotationen langsamer.
- Gegenüber der früheren Read-Lock-Lösung ist die Create-Performance deutlich verbessert.

Die neue value-only Optimierung sollte vor allem Update-Szenarien weiter verbessern. Create-Retries werden dadurch voraussichtlich kaum reduziert.

## 11. Aktuelle offene Punkte

Empfohlene Reihenfolge beim Fortsetzen:

1. Aktuellen Stand erneut benchmarken:
   - Create und Update getrennt betrachten
   - VisualVM-Kategorien vergleichen
2. Prüfen, ob `retryNodeBusy`/`retryRootBusy` im Update-Szenario deutlich sinken.
3. Bei stabilen Ergebnissen aktuellen Stand committen.
4. Danach Backoff-Strategie separat experimentieren:
   - Yield zunächst alle 1.024 statt alle 64 Retries
   - 24 und 64 Threads vergleichen
   - erst später eventuell 4.096 oder kein Yield
5. Vor algorithmischen Änderungen Retry-Ursachen weiter getrennt beobachten.
6. Legacy-Read-Lock-Fallback und `IdentityHashMap` noch nicht entfernen, bis der optimistische Pfad langfristig stabil ist.
7. Allgemeine Rebalance-Invalidierungen nicht ohne neues Balance-/Repair-Protokoll entfernen.

## 12. Erwartete nächste Messung

In VisualVM getrennte Snapshots für:

- Heavy create
- Heavy update

Relevant:

- `retryRootBusy`
- `retryNodeBusy`
- `retryEdgeChanged`
- `retryAfterWriteValidation`
- `Thread.yield`
- `waitForWriteLock`
- `rebalanceRepairWithWriteLocksImpl`

Erwartung nach `lockValueWrite()`:

- Update: deutlich weniger Root-/Node-Busy-Retries
- Create: ungefähr unverändert

## 13. Wiederaufnahme-Prompt

Für eine neue Session kann folgender Prompt verwendet werden:

> Lies bitte `SESSION_HANDOFF_2026-10-24.md` vollständig und prüfe danach den aktuellen Git-Diff von `AvlTree2mfr2.java`. Bevor wir die Arbeit am optimistischen Concurrent-AVL  ab Abschnitt 11 fortsetzen, versuche bitte zu klären, ob in insertOptimistically tatsächlich immer "continue retryInsertAtRoot" gemacht werden muss. das kostet sehr viel performance. Der aktuelle Stand enthält Retry-Diagnostik und einen value-only Write-Lock; der breite Versuch, Rebalance-Writer nicht mehr zu versionieren, war inkorrekt und wurde zurückgenommen. Verwende zur Validierung zunächst ausschließlich `AvlTreeConcurrencyInsertTest`.
> 

