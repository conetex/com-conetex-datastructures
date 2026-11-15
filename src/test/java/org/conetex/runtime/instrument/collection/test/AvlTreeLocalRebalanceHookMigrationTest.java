package org.conetex.runtime.instrument.collection.test;
import org.conetex.runtime.instrument.collection.AvlTree2mfr2;
class AvlTreeLocalRebalanceHookMigrationTest {
 @org.junit.jupiter.api.Test
 void callbacksRunOutsideIterationMonitorsAndOnlyForTestTrees() {
  boolean previous=AvlTree2mfr2.AbstractTree.isUseOptimisticInsert();
  try {
  for(boolean mode:new boolean[]{true,false}) {
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(mode);int[] calls={0};
   InstrumentedAvlTreeSupport.setLocalRebalanceCompletedTestHook((current,parent,next,direction)->{
    if(Thread.holdsLock(current)||Thread.holdsLock(parent))throw new AssertionError("locks retained");
    calls[0]++;
   });
   var map=new InstrumentedAvlTreeSupport.TestMap<Integer,String>();
   for(int i=0;i<200;i++)map.insertIntoTree(i,"v"+i);
   map.validateTree();if(calls[0]==0)throw new AssertionError("no callbacks");
   int before=calls[0];var ordinary=new AvlTree2mfr2.Map<Integer,String>();
   for(int i=0;i<200;i++)ordinary.insertIntoTree(i,"v"+i);
   ordinary.validateTree();if(calls[0]!=before)throw new AssertionError("production callback");
   InstrumentedAvlTreeSupport.clearLocalRebalanceCompletedTestHook();
  }
  } finally {
   InstrumentedAvlTreeSupport.clearLocalRebalanceCompletedTestHook();
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(previous);
  }
 }
}
