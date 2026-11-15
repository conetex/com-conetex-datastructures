package org.conetex.runtime.instrument.collection.test;
import org.conetex.runtime.instrument.collection.AvlTree2mfr2;
import java.util.*;
class AvlTreeRotationHookMigrationTest {
 @org.junit.jupiter.api.Test
 void callbacksPreserveRotationStateAndProductionIsolation() {
  boolean previousMode=AvlTree2mfr2.AbstractTree.isUseOptimisticInsert();
  try {
  Set<String> types=new HashSet<>(); Set<Long> ids=new HashSet<>(); int[] calls={0};
  InstrumentedAvlTreeSupport.setRotationCompletedTestHook((type,id,parent,original,heavy,inner,root,down)->{
   if(id<=0 || !ids.add(id)) throw new AssertionError("repair id");
   if(root.parent!=parent || (parent.left!=root && parent.right!=root)) throw new AssertionError("structure");
   for(AvlTree2mfr2.Node<?,?> n : new AvlTree2mfr2.Node<?,?>[]{root,down,heavy,inner}) {
    if(n!=null && n.height!=Math.max(n.left==null?0:n.left.height,n.right==null?0:n.right.height)+1) throw new AssertionError("height");
   }
   types.add(type);calls[0]++;
  });
  for(boolean mode:new boolean[]{true,false}) {
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(mode);
   for(int[] shape:new int[][]{{1,2,3},{3,2,1},{3,1,2},{1,3,2}}) {
    InstrumentedAvlTreeSupport.TestMap<Integer,String> map=new InstrumentedAvlTreeSupport.TestMap<>();
    for(int key:shape) map.insertIntoTree(key,"v"+key);
    map.validateTree();
   }
  }
  if(calls[0]!=8 || types.size()!=4) throw new AssertionError("coverage");
  AvlTree2mfr2.Map<Integer,String> ordinary=new AvlTree2mfr2.Map<>();
  for(int key:new int[]{1,2,3}) ordinary.insertIntoTree(key,"v"+key);
  if(calls[0]!=8) throw new AssertionError("production callback");
  InstrumentedAvlTreeSupport.clearRotationCompletedTestHook();
  } finally {
   InstrumentedAvlTreeSupport.clearRotationCompletedTestHook();
   AvlTree2mfr2.AbstractTree.setUseOptimisticInsert(previousMode);
  }
 }
}
