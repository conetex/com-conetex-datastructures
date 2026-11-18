ziel soll es sein, instrumentierung, die für test gebraucht wird,
aus der produktiven klasse zu entfernen. ich würde gern mit den TestHooks anfangen.
ich weiß nicht, welche weiteren möglichkeiten es gibt (Annotationen, aspektorientierung ...),
hatte mir aber vorgestellt, dass es ggf. möglich ist die instrumentierungen nur in einer 
erbenden klasse im testpaket zu machen.
dazu nüssten aber zum Beispiel die TestHooks immer nur am anfang oder ende einer methode 
angesprochen werden. dann ist in der erbenden klasse sowas wie 
 
@Override
method(){
  testHook.notify();
  super.method();
}
 
möglich.

was denkst du?


