Teilantwort 1 / Kurzfazit:

Unter einer wichtigen Annahme kann ich den von dir vermuteten Fehlerfall
zunächst NICHT konstruieren:

Annahme:
- Rotationen sind korrekt atomar bzgl. aller beteiligten Knoten/Links.
- Parent-Pointer werden konsistent aktualisiert.
- Ein Repair-Thread läuft wirklich entlang des aktuellen Parent-Pfades.
- Eine Rotation repariert den Knoten, an dem sie durchgeführt wird.
- Kein Thread entscheidet aufgrund veralteter Balance-/Height-Werte.

Dann gilt intuitiv:

Ein Knoten X, der durch eine Einfügung aus der Balance geraten ist,
kann durch eine fremde Rotation nicht einfach „vom Repair-Pfad verschwinden“,
ohne dass eine der folgenden Sachen passiert:

1. Die fremde Rotation findet UNTERHALB von X statt.
   Dann bleibt X weiterhin ein Ancestor des eingefügten Knotens.
   Der Repair-Pfad nach oben enthält X also weiterhin.

2. Die fremde Rotation findet AN X selbst statt.
   Dann wurde X gerade repariert.
   Dass X danach nicht mehr auf dem Pfad liegt, ist unproblematisch.

3. Die fremde Rotation findet OBERHALB von X statt.
   Dann bleibt X innerhalb des rotierten Teilbaums.
   Für einen Knoten unterhalb von X bleibt X weiterhin auf dem Parent-Pfad.

4. Die fremde Rotation ist eine einfache Rotation am Parent von X.
   Dann kann X zwar seine Position relativ zum Parent ändern,
   aber wenn X selbst unbalanciert ist, verschwindet X nicht einfach
   aus dem Pfad eines Knotens in seinem eigenen Teilbaum.

Daher scheint der spezielle vermutete Fehler:

    "Ein notwendiger Rebalance-Knoten wird durch eine konkurrierende Rotation
     aus dem aktuellen Repair-Pfad herausrotiert und deshalb übersehen"

unter diesen Annahmen nicht möglich zu sein.

Wichtig:
Das heißt noch NICHT, dass der Algorithmus korrekt ist.
Es heißt nur: Der konkrete von dir beschriebene Mechanismus
„notwendige Rotation liegt plötzlich nicht mehr auf dem aktuellen Pfad“
sieht unter sauberen atomaren Rotationen nicht nach dem eigentlichen Problem aus.

Ein viel wahrscheinlicherer Fehlermechanismus ist ein anderer:

    Die sequentielle AVL-Eigenschaft
        "Nach einer Einfügung muss maximal einmal rotiert werden"
    gilt nur relativ zu genau EINER Einfügung und einem konsistenten Zustand.

Bei konkurrierenden Einfügungen kann ein Thread nach seiner eigenen Rotation
nicht mehr sicher annehmen:

    "Oberhalb kann nichts mehr kaputt sein."

Denn während seines Repairs können andere Threads Höhen in Nachbar- oder
Unterteilbäumen verändert haben.

Das mögliche Problem ist also eher:

    Nicht:
        "Der notwendige Knoten liegt nicht mehr auf meinem aktuellen Pfad."

    Sondern:
        "Ich stoppe nach meiner ersten Rotation,
         obwohl der Zustand oberhalb durch parallele Änderungen inzwischen
         trotzdem unausgeglichen ist."

Ich würde als nächsten Schritt versuchen, genau dafür ein konkretes
ASCII-Beispiel mit Höhen zu konstruieren.