package org.conetex.runtime.instrument.collection.test;
import org.conetex.runtime.instrument.collection.AvlTree2mfr2;
import java.util.*;
class AvlTreeChildPublicationHookMigrationTest {
 @org.junit.jupiter.api.Test
 void publicationCallbacksPreserveStateAndExistingEmptyRootContract() {
  boolean previous=AvlTree2mfr2.AbstractTree.isUseOptimisticInsert();
  try {
  for(boolean mode:new boolean[]{true,false}) {
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(mode);
   List<Integer> seen=new ArrayList<>();
   InstrumentedAvlTreeSupport.setChildPublishedTestHook(n->{
    var parent=(AvlTree2mfr2.Node<?,?>)n.parent;
    if(parent.left!=n && parent.right!=n)throw new AssertionError("not published");
    if(n.height!=1 || n.left!=null || n.right!=null)throw new AssertionError("not fresh leaf");
    seen.add((Integer)n.key);
   });
   var map=new InstrumentedAvlTreeSupport.TestMap<Integer,String>();
   for(int key:new int[]{20,10,30,5,15,25,35})map.insertIntoTree(key,"v"+key);
   List<Integer> expected=mode?List.of(10,30,5,15,25,35):List.of(20,10,30,5,15,25,35);
   if(!seen.equals(expected))throw new AssertionError(seen.toString());
   map.insertIntoTree(10,"updated");
   if(!seen.equals(expected))throw new AssertionError("update callback");
   map.validateTree();
   var ordinary=new AvlTree2mfr2.Map<Integer,String>();ordinary.insertIntoTree(1,"a");ordinary.insertIntoTree(2,"b");
   if(!seen.equals(expected))throw new AssertionError("production callback");
   InstrumentedAvlTreeSupport.clearChildPublishedTestHook();
  }
  } finally {
   InstrumentedAvlTreeSupport.clearChildPublishedTestHook();
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(previous);
  }
 }
}
