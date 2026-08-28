package org.conetex.runtime.instrument.collection;

import java.util.Iterator;
import java.util.function.Consumer;

/**
 * Experimental AVL tree implementation that keeps node identities stable.
 *
 * <p>The important difference to {@link AvlTree} is that rotations do not build
 * replacement subtrees. A rotation keeps the upper node object as the root of
 * the rotated subtree and swaps/distributes the content between the two nodes
 * involved in the edge rotation. Therefore a parent pointer, including the tree
 * root pointer, does not need to be committed after a rotation.</p>
 */
public final class AvlTree2mfr2 {

    // DEBUG ONLY: Set to false for production to avoid memory leak!
    private static final boolean xDEBUG_PATHS = false;

    private static void pauseAfterBlockedRebalanceRetryIns(int retryCount) {
        //blocker.waitForMe();

        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();

    }

    private static void pauseAfterBlockedRebalanceRetryIns(int retryCount, NodeBlocker blocker) {
        //synchronized (blocker){}

        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();

    }

    private static void pauseAfterBlockedRebalanceRetryDel(int retryCount, NodeBlocker blocker) {
        //blocker.waitForMe();
        /*
        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();
        */
    }

    private static void pauseAfterBlockedRebalanceRetryRead(int retryCount, NodeBlocker blocker) {
//        blocker.waitForMe();
//        if ((retryCount & 63) == 0) { blocker.waitForMe(); }
/*
        if ((retryCount & 63) == 0) {
            Thread.yield();
            return;
        }
        Thread.onSpinWait();
*/
    }

    public interface ValueFactory<V> {
        V create();
    }

    public interface ValueUpdate<V> {
        V update(V existingValue);
    }

    public interface Entry<K extends Comparable<K>, V> extends AvlTree.Entry<K, V> {
        K key();

        V value();

        AbstractNode<K, V> n();
    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value,
                                                             AbstractNode<K, V> n) implements Entry<K, V> {
    }

    private AvlTree2mfr2() {
    }

    static class NodeBlocker<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        Thread t = null;
        V v = null;
        K k = null;

        private NodeBlocker(ValueFactory<V> valueFactory) {
            super(null, null);
            this.t = Thread.currentThread();
            this.v = valueFactory.create();
        }

        private NodeBlocker(K keyToDelete) {
            super(null, null);
            this.t = Thread.currentThread();
            this.k = keyToDelete;
        }

        @Override
        public int insertRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Operation makeParentGrantParentsChild, Operation makeThisParentsChilds, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
            synchronized (this) {
                //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
                System.err.println("RETRY insertRecursiveNEW");
                return -1;
            }
        }

        @Override
        public int insertRecursiveNEW2(//String path,
                                       NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            System.err.println("do not call me insertRecursiveNEW2");
            return -1;
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 0;
        }

        @Override
        synchronized Node<K, V> find(K keyToFind) {
            System.err.println("do not call me find");
            return null;
        }


        @Override
        synchronized int rebalanceLeft(NodeBlocker<K, V> blocker) {
            System.err.println("do not call me rebalanceLeft");
            return 0;
        }

        @Override
        synchronized protected int rebalanceRight(NodeBlocker<K, V> blocker) {
            System.err.println("do not call me rebalanceRight");
            return 0;
        }


        @Override
        synchronized public int deleteRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Assigment<K, V> makeThisParentsChilds, K keyToDelete) {
            System.err.println("RETRY deleteRecursiveNEW");
//            this.waitForMe();
            //this.lockNode();
            //this.unlockNode();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return 1;
//            }
        }

        @Override
        synchronized void recalculateHeightNEW() {
            System.err.println("do not call me recalculateHeightNEW");
        }

        @Override
        synchronized Node<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Assigment<K, V> referenceToDeleted, Node<K, V> deleted) {
            System.err.println("RETRY deleteMinRight");
//            this.waitForMe();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return null;
//            }
        }


        @Override
        synchronized Node<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> referenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin) {
            System.err.println("RETRY deleteMinRight");
//            this.waitForMe();
//            synchronized (this) {
            //System.out.println("try insertRecursiveNEW again " + this + " - " + Thread.currentThread());
            return null;
//            }
        }

        int height = 0;

        @Override
        public int height() {
            //System.err.println("do not call me height");
            return this.height;
        }

        public synchronized void waitForMe() {
            //System.out.println("waiting for blocker " + this + " - " + Thread.currentThread());
            synchronized (this) {;
                //System.out.println("waited for blocker " + this + " - " + Thread.currentThread());
            }
        }

        @Override
        synchronized AbstractNode<K, V> right() {
            //System.err.println("do not call me right");
            return null;
        }

        @Override
        synchronized AbstractNode<K, V> left() {
            //System.err.println("do not call me left");
            return null;
        }

        @Override
        synchronized int balanceNEW() {
            System.err.println("do not call me balanceNEW");
            return 0;
        }

        private Thread lockOwner;
        private int lockDepth;

        private synchronized void lockNode() {
            Thread current = Thread.currentThread();
            boolean interrupted = false;
            while (this.lockOwner != null && this.lockOwner != current) {
                try {
                    this.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            this.lockOwner = current;
            this.lockDepth++;
            if (interrupted) {
                current.interrupt();
            }
        }

        private synchronized void unlockNode() {
            Thread current = Thread.currentThread();
            if (this.lockOwner != current) {
                throw new IllegalMonitorStateException("node is not locked by current thread");
            }
            this.lockDepth--;
            if (this.lockDepth == 0) {
                this.lockOwner = null;
                this.notifyAll();
            }
        }


    }


    public static class MapNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapNode(Node<K, V> left, K key, V value, Node<K, V> right, int heigh) {
            super(left, key, value, right, heigh);
        }

    }


    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapLeafNode(K key, V value) {
            super(null, key, value, null, 1);
        }
    }

    static class Node<K extends Comparable<K>, V> extends AbstractNode<K, V> {

        @Override
        public int height() {
            return height;
        }

        @Override
        AbstractNode<K, V> right() {
            return this.right;
        }

        @Override
        AbstractNode<K, V> left() {
            return this.left;
        }

        private volatile int height = 1;

        volatile AbstractNode<K, V> left;
        volatile AbstractNode<K, V> right;


        private Node(AbstractNode<K, V> left, K key, V value, AbstractNode<K, V> right, int height) {
            super(key, value);
            this.left = left;
            this.right = right;
            this.height = height;
        }

        @Override
        int balanceNEW() {
            //synchronized (this) {
            if (this.left == null) {
                if (this.right == null) {
                    return 0;
                }
                //synchronized (this.right) {
                return -this.right.height();
                //}
            }
            //synchronized (this.left) {
            if (this.right == null) {
                return this.left.height();
            }
            //synchronized (this.right) {
            return this.left.height() - this.right.height();
            //}
            //}
            //}
        }

        @Override
        void recalculateHeightNEW() {
            //synchronized (this) {
            if (this.left == null) {
                if (this.right == null) {
                    this.height = 1;
                    return;
                }
                //synchronized (this.right) {
                this.height = this.right.height() + 1;
                return;
                //}
            }
            //synchronized (this.left) {
            if (this.right == null) {
                this.height = this.left.height() + 1;
                return;
            }
            //synchronized (this.right) {
            this.height = Math.max(this.left.height(), this.right.height()) + 1;
            return;
            //}
            //}
            //}
        }

        public static int RETRY = -1;
        public static int BALANCED = 1;







        public static int ONECHILD = 40;                       // 0 can not be                ok

        // DONE
        public static int OK_UPDATE = 20;                      // 0 we have done our job
        public static int OK_NEW_SIBLING_NOT_HIGHER = 31;      // 0 we have done our job
        public static int OK_ROTATED = 4;                      // 0 we have done our job
        public static int x_NEW_SIBLING_HIGHER = -30;          // 1 can not beheight changed

        public static int BALANCED_BUT_HIGHER = -2;            // 1 can not be height changed
        public static int BALANCED_BUT_HIGHER_NULL = -12;      // 1 can not be height changed

        // TODO
        public static int NEW_ALONE = -50;                     // 1 height changed
        public static int CANT_HANDLE_NEW_ON_LOST_CHILD = -60;
        public static int CANT_HANDLE_NEW_ON_NULL = 21;        // 0 can not be

        @Override
        public int insertRecursiveNEW2(//String path,
                                       NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            int cmp = //this.compareThisKeyTo(keyToInsert);//
             this.key == null ? 1 : keyToInsert.compareTo(this.key);

            if (cmp < 0) {
                Node<K, V> childNode;
                int oldChildNodeHight = 0;
                synchronized (blocker) {
                    synchronized (this) {
                        if (this.left == null) {
                            if (this.right == null) {
                                this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                makeThisParentsChild.execute();
                                //this.validateNode(null, null, false);
                                return NEW_ALONE;
                            }
                            //if (this.right instanceof NodeBlocker<K, V>) {
                            //    continue;
                            //}
                            //synchronized (this.right) {
                            this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                            int oldHeight = this.height;
                            //this.height = Math.max(1, this.right.height()) + 1;
                            makeThisParentsChild.execute();
                            //this.validateNode(null, null, false);
                            //return Math.max(1, this.right.height()) + 1 == oldHeight ? NEWSIBLING_NOT_HIGHER : NEWSIBLING_HIGHER;
                            return OK_NEW_SIBLING_NOT_HIGHER;
                            //}
                        }
                        while (true) {
                            synchronized (this.left) {
                                if (this.left instanceof Node<K, V> thisleft) {
                                    childNode = thisleft;
                                    //blocker.height = thisleft.height;
                                    oldChildNodeHight = thisleft.height;
                                    this.left = blocker;
                                    makeThisParentsChild.execute();
                                    break;
                                } else {
                                    continue;
                                }
                            }
                        }
                    }
                }

                int re = childNode.insertRecursiveNEW2(//""//path + "+" + this.key,
                        blocker, () -> {
                    //while (true) {
                    //synchronized (this) {
                        if (this.right == null) {
                            this.left = childNode;
                            //this.height = this.left.height() + 1;
                            //this.left.validateNode(null, null, true);
                            return -3;
                        }
                        //if (this.right instanceof NodeBlocker<K, V>) {
                        //    continue;
                        //}
                        //synchronized (this.right) {
                        this.left = childNode;
                        //this.height = Math.max(this.left.height(), this.right.height()) + 1;
                        //this.left.validateNode(null, null, true);
                        return -3;
                        //}
                    //}
                    //}
                }, keyToInsert, valueFactory, valueUpdate);


/*
                if (re > 0) {
                    //return re;
                }



                if(re == CANT_HANDLE_NEW_ON_NULL || re == ONECHILD){
                    //System.err.println("this can not be with insert only! " + re);
                    // LEAF can be after rotate down
                    // we have done our job <-thats a bug
                    //return re; <-thats a bug
                }


                if(re == x_NEW_SIBLING_HIGHER){
                    //System.err.println("this can not be with insert only! " + re);
                    // work on that <-thats a bug
                    //return re; // must be caused by another insert, so leaf it like is
                    if(childNode == this.left){
                        //System.out.println("yes NEWSIBLING_HIGHER r " + re);
                        //return re;
                    }
                    //System.out.println("no NEWSIBLING_HIGHER r " + re);
                }
                synchronized (this) {
                    if(re == BALANCED_NOT_HIGHER || re == BALANCED_NOT_HIGHER_NULL){
                        if(childNode == this.left){
                            //System.out.println("yes BALANCED_NOT_HIGHER r " + re);
                            return re;
                        }
                        //System.out.println("no BALANCED_NOT_HIGHER r " + re);
                        //System.err.println("how can this be with insert only? " + re);
                        // BALANCED_NOT_HIGHER can be after rotate down
                        // we have done our job<-thats a bug
                        //return re;<-thats a bug we still have to report "maybe rotate to the remaining parents" but we can optimize here...
                    }
                }*/

                if(re == OK_UPDATE){
                    // we have done our job there is no job
                    return re;
                }
                if(re == OK_NEW_SIBLING_NOT_HIGHER){
                    // we have done our job there is no job
                    return re;
                }
                if(re == OK_ROTATED){
                    // we have done our job there was a job
                    return re;
                }


                /*if (re > 0) {
                    synchronized (this){
                        if(this.left == null){
                            System.out.println("left is null | " + re);
                        }
                        else{
                            if(! (this.left instanceof Node<K, V>)){
                                //System.out.println("! (this.left instanceof Node<K, V>) | " + re);
                            }
                            else {


                                if(oldChildNodeHight != this.left.height()){
                                    if(this.left != childNode){
                                        System.out.println(">this.left != childNode upps left: oldChildNodeHight != this.left.height() " + oldChildNodeHight + "!=" + this.left.height() + " | "+ keyToInsert + "> " + path + "#" + this.left.key + ": " + re);
                                    }
                                    else{
                                        System.out.println("   upps left: oldChildNodeHight != this.left.height() " + oldChildNodeHight + "!=" + this.left.height() + " | "+ keyToInsert + "> " + path + "#"  + this.left.key + ": " + re);
                                    }
                                }
                                else{
                                    if(this.left != childNode){
                                        System.out.println("this.left != childNode | " + keyToInsert + "> "+ path + "#"  + this.left.key + ": " + re);
                                    }
                                }
                                if(this.height <= this.left.height()){
                                    System.out.println("upps left: this.height == this.left.height() " + this.height + "<=" + this.left.height() + " | "+ keyToInsert + "> " + path + "#"  + this.left.key + ": " + re);
                                }
                                if(this.height < this.left.height()){
                                //    System.out.println("upps left: this.height < this.left.height() " + this.height + "<" + this.left.height() + " | "+ keyToInsert + "> " + path + "#"  + this.left.key + ": " + re);
                                }
                            }
                        }
                    }
                    //if(this.left != null && this.left instanceof Node<K, V> && oldChildNodeHight != this.left.height()){
                    //    System.out.println("upps left: oldChildNodeHight != this.left.height() " + oldChildNodeHight + "!=" + this.left.height() + " | " + re);
                    //}
                    //return re;
                }*/

                synchronized (blocker) {
                    synchronized (this) {
                        if (this.left == null) {
                            //this.validateNode(null, null, false);
                            return CANT_HANDLE_NEW_ON_NULL;
                        }
                        while (true) {
                            if (this.left instanceof Node<K, V> thisleftNode) {
                                synchronized (this.left) {
                                    if (re == CANT_HANDLE_NEW_ON_LOST_CHILD) {
                                        if (childNode != this.left) {
                                            System.out.println("yes CANT_HANDLE one more ... r " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                    }
                                    if (re == NEW_ALONE) {
                                        if (childNode != this.left) {
                                            System.out.println("yes CANT_HANDLE NEW_ALONE l " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        // work on that
                                    }
                                    if (re == BALANCED_BUT_HIGHER || re == BALANCED_BUT_HIGHER_NULL) {
                                        //System.err.println("this can not be with insert only! " + re);
                                        if (childNode != this.left) {
                                            System.out.println("yes CANT_HANDLE BALANCED_BUT_HIGHER l " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        // work on that
                                    }
                                    int oldHeight = this.height;
                                    if (this.right == null) {

                                        //if (this.left instanceof Node<K, V> thisleftNode) {
                                        //synchronized (this.left) {
                                        int oldHeightL = this.height;
                                        int balanced = rebalanceSTATICnew(
                                                thisleftNode,
                                                (child) -> {
                                                    this.left = child;
                                                    if (this.height != this.left.height() + 1) {
                                                        //System.err.println("upps xl");
                                                    }
                                                }
                                        );
                                        if (balanced == RETRY) {
                                            continue;
                                        }
                                        if (balanced == OK_ROTATED) {
                                            return OK_ROTATED;
                                        }
                                        this.height = this.left.height() + 1;
                                        //this.left.validateNode(null, null, false);
                                        if (this.height <= oldHeight) {
                                            // System.err.println("how can this be? " + re);
                                        }
                                        return BALANCED_BUT_HIGHER_NULL;
                                        //return this.height <= oldHeight ? BALANCED_NOT_HIGHER_NULL : BALANCED_BUT_HIGHER_NULL;
                                        //}
                                        //}
                                        //continue;
                                    }
                                    while (true) {
                                        if (this.right instanceof NodeBlocker<K, V>) {
                                            synchronized (this.right) {
                                                //if (this.left instanceof Node<K, V> thisleftNode) {
                                                //synchronized (this.left) {
                                                int oldHeightLR = this.height;
                                                int balanced = rebalanceSTATICnew(
                                                        thisleftNode,
                                                        (child) -> {
                                                            this.left = child;
                                                            //this.height = Math.max(this.right.height(), this.left.height()) + 1;
                                                            if (this.height != Math.max(this.left.height(), this.right.height()) + 1) {
                                                                //System.err.println("upps xlr");
                                                            }
                                                        }
                                                );
                                                if (balanced == RETRY) {
                                                    continue;
                                                }
                                                if (balanced == OK_ROTATED) {
                                                    return OK_ROTATED;
                                                }
                                                this.height = Math.max(this.left.height(), this.right.height()) + 1;
                                                //this.left.validateNode(null, null, false);
                                                if (this.height > oldHeight + 1) {
                                                    //System.out.println("upps might be: this.height > oldHeight + 1 " + this.height + ">" + (oldHeight + 1));
                                                }
                                                if (this.height <= oldHeight) {
                                                    System.err.println("upps2 l " + re);
                                                    // System.err.println("how can this be? " + re);
                                                }
                                                return BALANCED_BUT_HIGHER;
                                                //return this.height == oldHeightLR ? BALANCED_NOT_HIGHER : BALANCED_BUT_HIGHER;
                                                //}
                                                //}
                                            }
                                        } else {
                                            synchronized (this.right) {;}
                                            continue;
                                        }
                                    }
                                }
                            }
                            else{
                                synchronized (this.left){;}
                                continue;
                            }
                        }
                    }
                }
            }

            if (cmp > 0) {
                Node<K, V> childNode;
                int oldChildNodeHight = 0;
                synchronized (blocker) {
                    synchronized (this) {
                        if (this.right == null) {
                            if (this.left == null) {
                                this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                makeThisParentsChild.execute();
                                //this.validateNode(null, null, false);
                                return NEW_ALONE;
                            }
                            //if (this.left instanceof NodeBlocker<K, V>) {
                            //    continue;
                            //}
                            //synchronized (this.left) {
                            int oldHeight = this.height;
                            this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                            //this.height = Math.max(1, this.left.height()) + 1;
                            makeThisParentsChild.execute();
                            //this.validateNode(null, null, false);
                            //return Math.max(1, this.left.height()) + 1 == oldHeight ? NEWSIBLING_NOT_HIGHER : NEWSIBLING_HIGHER;
                            return OK_NEW_SIBLING_NOT_HIGHER;
                            //}
                        }
                        while (true) {
                            synchronized (this.right) {
                                if (this.right instanceof Node<K, V> thisright) {
                                    childNode = thisright;
                                    //blocker.height = thisright.height;
                                    oldChildNodeHight = thisright.height;
                                    this.right = blocker;
                                    makeThisParentsChild.execute();
                                    break;
                                } else {
                                    continue;
                                }
                            }
                        }
                    }
                }

                int re = childNode.insertRecursiveNEW2(//""//path + "+" + this.key,
                         blocker, () -> {
                    //while (true) {
                    //synchronized (this) {
                        if (this.left == null) {
                            this.right = childNode;
                            //this.height = this.right.height() + 1;
                            //this.right.validateNode(null, null, true);
                            return -3;
                        }
                        //if (this.left instanceof NodeBlocker<K, V>) {
                        //    continue;
                        //}
                        //synchronized (this.left) {
                        this.right = childNode;
                        //this.height = Math.max(this.left.height(), this.right.height()) + 1;
                        //this.right.validateNode(null, null, true);
                        return -3;
                        //}
                    //}
                    //}
                }, keyToInsert, valueFactory, valueUpdate);


/*
                if (re > 0) {
                    //return re;
                }



                if(re == CANT_HANDLE_NEW_ON_NULL || re == ONECHILD){
                    //System.err.println("this can not be with insert only! " + re);
                    // LEAF can be after rotate down
                    // we have done our job <-thats a bug
                    //return re; <-thats a bug
                }


                if(re == x_NEW_SIBLING_HIGHER){
                    //System.err.println("this can not be with insert only! " + re);
                    // work on that <-thats a bug
                    //return re; // must be caused by another insert, so leaf it like is
                    if(childNode == this.right){
                        //System.out.println("yes NEWSIBLING_HIGHER r " + re);
                        //return re;
                    }
                    //System.out.println("no NEWSIBLING_HIGHER l " + re);
                }
                synchronized (this) {
                    if(re == BALANCED_NOT_HIGHER || re == BALANCED_NOT_HIGHER_NULL){
                        if(childNode == this.right){
                            //System.out.println("yes BALANCED_NOT_HIGHER l " + re);
                            return re;
                        }
                        //System.out.println("no BALANCED_NOT_HIGHER l " + re);
                        //System.err.println("how can this be with insert only? " + re);
                        // BALANCED_NOT_HIGHER can be after rotate down
                        // we have done our job<-thats a bug
                        //return re;<-thats a bug we still have to report "maybe rotate to the remaining parents" but we can optimize here...
                    }
                }*/

                if(re == OK_UPDATE){
                    // we have done our job there is no job
                    return re;
                }
                if(re == OK_NEW_SIBLING_NOT_HIGHER){
                    // we have done our job there is no job
                    return re;
                }
                if(re == OK_ROTATED){
                    // we have done our job there was a job
                    return re;
                }

                /*if (re > 0) {

                    synchronized (this){
                        if(this.right == null){
                            System.out.println("right is null | " + re);
                        }
                        else {

                            if (!(this.right instanceof Node<K, V>)) {
                                //System.out.println("! (this.right instanceof Node<K, V>) | " + re);
                            } else {

                                if (oldChildNodeHight != this.right.height()) {
                                    if (this.right != childNode) {
                                        System.out.println(">this.right != childNode upps right: oldChildNodeHight != this.left.height() " + oldChildNodeHight + "!=" + this.right.height() + " | " + keyToInsert + "> "+ path + "#"  + this.right.key + ": " + re);
                                    }
                                    else{
                                        System.out.println("   upps right: oldChildNodeHight != this.left.height() " + oldChildNodeHight + "!=" + this.right.height() + " | "+ keyToInsert + "> "  + path + "#" + this.right.key + ": " + re);
                                    }
                                }
                                else{
                                    if (this.right != childNode) {
                                        System.out.println("this.right != childNode | " + keyToInsert + "> " + this.key + ": "  + path + "#" + this.right.key + ": " + re);
                                    }
                                }
                                if (this.height <= this.right.height()) {
                                    System.out.println("upps right: this.height == this.left.height() " + this.height + "<=" + this.right.height() + " | "+ keyToInsert + "> " + path + "#"  + this.right.key + ": " + re);
                                }
                                if (this.height < this.right.height()) {
                                //    System.out.println("upps right: this.height < this.left.height() " + this.height + "<" + this.right.height() + " | "+ keyToInsert + "> " + path + "#"  + this.right.key + ": " + re);
                                }
                            }
                        }
                    }

                    //if(this.right != null && this.right instanceof Node<K, V> && oldChildNodeHight != this.right.height()){
                    //    System.out.println("upps right: oldChildNodeHight != this.right.height() " + oldChildNodeHight + "!=" + this.right.height() + " | " + re);
                    //}
                    //return re;
                }*/

                synchronized (blocker) {
                    synchronized (this) {
                        if (this.right == null) {
                            //this.validateNode(null, null, false);
                            return CANT_HANDLE_NEW_ON_NULL;
                        }
                        while (true) {
                            if (this.right instanceof Node<K, V> thisrightNode) {
                                synchronized (this.right) {
                                    if (re == CANT_HANDLE_NEW_ON_LOST_CHILD) {
                                        if (childNode != this.right) {
                                            System.out.println("yes CANT_HANDLE one more ... r " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                    }
                                    if (re == NEW_ALONE) {
                                        if (childNode != this.right) {
                                            System.out.println("yes CANT_HANDLE NEW_ALONE r " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        // work on that
                                    }
                                    if (re == BALANCED_BUT_HIGHER || re == BALANCED_BUT_HIGHER_NULL) {
                                        //System.err.println("this can not be with insert only! " + re);
                                        if (childNode != this.right) {
                                            System.out.println("yes CANT_HANDLE BALANCED_BUT_HIGHER r " + re);
                                            return CANT_HANDLE_NEW_ON_LOST_CHILD;
                                        }
                                        // work on that
                                    }
                                    int oldHeight = this.height;
                                    if (this.left == null) {

                                        //if (this.right instanceof Node<K, V> thisrightNode) {
                                        //synchronized (this.right) {
                                        int oldHeightR = this.height;
                                        int balanced = rebalanceSTATICnew(
                                                thisrightNode,
                                                (child) -> {
                                                    this.right = child;
                                                    //this.height = this.right.height() + 1;
                                                    if (this.height != this.right.height() + 1) {
                                                        //System.err.println("upps xr");
                                                    }
                                                }
                                        );
                                        if (balanced == RETRY) {
                                            continue;
                                        }
                                        if (balanced == OK_ROTATED) {
                                            return OK_ROTATED;
                                        }
                                        this.height = this.right.height() + 1;
                                        //this.right.validateNode(null, null, false);
                                        if (this.height <= oldHeight) {
                                            // System.err.println("how can this be? " + re);
                                        }
                                        return BALANCED_BUT_HIGHER_NULL;
                                        //return this.height <= oldHeight ? BALANCED_NOT_HIGHER_NULL : BALANCED_BUT_HIGHER_NULL;
                                        //}
                                        //}
                                        //continue;
                                    }
                                    while (true) {
                                        if (this.left instanceof Node<K, V>) {
                                            synchronized (this.left) {
                                                //if (this.right instanceof Node<K, V> thisrightNode) {
                                                //synchronized (this.right) {
                                                int oldHeightLR = this.height;
                                                int balanced = rebalanceSTATICnew(
                                                        thisrightNode,
                                                        (child) -> {
                                                            this.right = child;
                                                            //this.height = Math.max(this.right.height(), this.left.height()) + 1;
                                                            if (this.height != Math.max(this.left.height(), this.right.height()) + 1) {
                                                                //System.err.println("upps xrl");
                                                            }
                                                        }
                                                );
                                                if (balanced == RETRY) {
                                                    continue;
                                                }
                                                if (balanced == OK_ROTATED) {
                                                    return OK_ROTATED;
                                                }
                                                this.height = Math.max(this.left.height(), this.right.height()) + 1;
                                                //this.left.validateNode(null, null, false);
                                                if (this.height > oldHeight + 1) {
                                                    //System.err.println("upps3");
                                                }
                                                if (this.height <= oldHeight) {
                                                    System.err.println("upps2 r " + re);
                                                    // System.err.println("how can this be? " + re);
                                                }
                                                return BALANCED_BUT_HIGHER;
                                                //return this.height == oldHeightLR ? BALANCED_NOT_HIGHER : BALANCED_BUT_HIGHER;
                                                //}
                                                //}
                                            }
                                        } else {
                                            synchronized (this.left) {;}
                                            continue;
                                        }
                                    }
                                }
                            }
                            else{
                                synchronized (this.right){;}
                                continue;
                            }
                        }
                    }
                }
            }

            synchronized (this) {
                this.value = valueUpdate.update(this.value);
                makeThisParentsChild.execute();
                //this.validateNode(null, null, false);
                return OK_UPDATE;
            }

        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return keyToInsert.compareTo(this.key);
        }

        @Override
        public int insertRecursiveNEW(NodeBlocker<K, V> blocker, Operation xmakeParentGrantParentsChild, Operation makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToInsert.compareTo(this.key);

            if (cmp == 0) {
                synchronized (this) {
                    this.value = valueUpdate.update(this.value);
                }
                //makeParentGrantParentsChild.execute();
                makeThisParentsChild.execute();
                return 0;
            }

//            synchronized (this) {
//                makeParentGrantParentsChild.execute();
//            }

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            synchronized (blocker) {;}
            int re;
            int retryCount = 0;
            AbstractNode<K, V> childNode;
            if (cmp < 0) {
                retryCount = 0;
                synchronized (blocker) {
                    do {
                        synchronized (this) {
                            if (this.left == null) {

                                if (this.right != null && this.right instanceof NodeBlocker<K, V> nb) { // this.right has to be clear because we call this.recalculateHeightNEW()
                                    pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                                    re = -1;
                                    continue;
                                }

                                int oldHeight = this.height;
                                this.left = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                                this.recalculateHeightNEW();
                                makeThisParentsChild.execute();
                                return this.height == oldHeight ? 0 : 1;
                            }
                            if (this.left instanceof NodeBlocker<K, V> nb) {
                                pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                                re = -1;
                                continue;
                            }
                            //}
                            //    synchronized (this) {
                            childNode = this.left;
                            this.left = blocker;
                            makeThisParentsChild.execute();
                            break;
                        }

                    } while (true);
                }

                do {
                    if (childNode == null) {
                        System.out.println("uups 1");
                    }
                    if (childNode instanceof NodeBlocker<K, V>) {
                        System.out.println("uups 2");
                    }
                    AbstractNode<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEW(blocker, makeThisParentsChild, () -> {
                        //synchronized (this) {
                        this.left = finalChildNode;
                        //}
                    }, keyToInsert, valueFactory, valueUpdate);
                    //re = childNode.insertRecursiveNEWL(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);
//                    makeThisParentsChilds.execute();
                if (re > 0) {
                    synchronized (blocker) {
                        re = this.rebalanceLeft(blocker);
                        retryCount = 0;
                        while (re == -1) {
                            pauseAfterBlockedRebalanceRetryIns(++retryCount);
                            re = this.rebalanceLeft(blocker);
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft again " + Thread.currentThread());
                        }
                    }
                }
                //makeThisParentsChilds.execute();
                //AvlTreeValidator.checkNodeNoExec(this, null, null);
                return re;
            } else {
                retryCount = 0;
                synchronized (blocker) {
                    do {
                        synchronized (this) {
                            if (this.right == null) {

                                if (this.left != null && this.left instanceof NodeBlocker<K, V> nb) { // this.right has to be clear because we call this.recalculateHeightNEW()
                                    pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                                    re = -1;
                                    continue;
                                }

                                int oldHeight = this.height;
                                this.right = new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
                                this.recalculateHeightNEW();
                                makeThisParentsChild.execute();
                                return this.height == oldHeight ? 0 : 1;
                            }
                            if (this.right instanceof NodeBlocker<K, V> nb) {
                                pauseAfterBlockedRebalanceRetryIns(++retryCount, nb);
                                re = -1;
                                continue;
                            }
                            //}
                            //    synchronized (this) {
                            childNode = this.right;
                            this.right = blocker;
                            makeThisParentsChild.execute();
                            break;
                        }

                    } while (true);
                }

                do {
                    if (childNode == null) {
                        System.out.println("uups 3");
                    }
                    if (childNode instanceof NodeBlocker<K, V>) {
                        System.out.println("uups 4");
                    }
                    AbstractNode<K, V> finalChildNode = childNode;
                    re = childNode.insertRecursiveNEW(blocker, makeThisParentsChild, () -> {
                        //synchronized (this) {
                        this.right = finalChildNode;
                        //}
                    }, keyToInsert, valueFactory, valueUpdate);
                    //re = childNode.insertRecursiveNEWR(blocker, this, keyToInsert, valueFactory, valueUpdate);
                } while (re == -1);
//                    makeThisParentsChilds.execute();
                if (re > 0) {
                    synchronized (blocker) {
                        re = this.rebalanceRight(blocker);
                        retryCount = 0;
                        while (re == -1) {
                            pauseAfterBlockedRebalanceRetryIns(++retryCount);
                            re = this.rebalanceRight(blocker);
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceRight again " + Thread.currentThread());
                        }
                    }
                }
                //makeThisParentsChilds.execute();
                //AvlTreeValidator.checkNodeNoExec(this, null, null);
                return re;
            }
            //
        }

        /// /////////////////////////////////////////////////

        @Override
        AbstractNode<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin) {
            AbstractNode<K, V> childNode;
            AbstractNode<K, V> re;
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        if (this.right == null) {
                            // delete min operation
                            if (parentOfMin != null) {
                                parentOfMin.left = null;
                                parentOfMin.recalculateHeightNEW();
                            }
                            // delete this node - successor not needed
                            //referenceToDeleted.assign( this );
                            this.left = deleted.left;
                            unblockDeleted.execute();
                            this.right = deleted.right;
                            this.recalculateHeightNEW();
                            return this;
                        }
                        // delete min operation
                        if (parentOfMin != null) {
                            parentOfMin.left = this.right;
                            parentOfMin.recalculateHeightNEW();
                        }
                        // delete this node - successor is right
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left;
                        unblockDeleted.execute();
                        this.right = deleted.right;
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = this.left;
                    this.left = blockerFromParent;
                }

                AbstractNode<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
                            }
                        },
                        unblockDeleted,
                        // replace deleted node by min operation
                        xreferenceToDeleted,
                        deleted,
                        // parent of min
                        this
                );

            } while (re == null);

            while (this.rebalanceLeft(blockerFromParent) == -1) {
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            unblockParent.execute();

            return re;
        }

        @Override
        AbstractNode<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockDeleted, Assigment<K, V> xreferenceToDeleted, Node<K, V> deleted) {
            AbstractNode<K, V> childNode;
            AbstractNode<K, V> re;
            do {

                synchronized (this) {
                    if (this.left == null) {
                        // this is min
                        // replace deleted by this node
                        //referenceToDeleted.assign( this );
                        this.left = deleted.left; // we know: deleted.right == this. so do not assign anything to this.right
                        this.recalculateHeightNEW();
                        return this;
                    }
                    childNode = this.left;
                    this.left = blockerFromParent;
                }

                AbstractNode<K, V> finalChildNode = childNode;
                re = childNode.deleteMinLeft(
                        blockerFromParent,
                        // unblock operation
                        () -> {
                            synchronized (this) {
                                this.left = finalChildNode;
                            }
                        },
                        unblockDeleted,
                        // replace deleted node by min operation
                        xreferenceToDeleted,
                        deleted,
                        // parent of min
                        this
                );

            } while (re == null);

            while (this.rebalanceLeft(blockerFromParent) == -1) {
                // since we makeThisParentsChilds later this does not happen often
                //System.out.println("try rebalanceLeft delete min again " + Thread.currentThread());
            }

            // perform unblock operation
            // to late: unblockDeleted.execute();

            return re;
        }


        public int deleteRecursiveNEW(NodeBlocker<K, V> blocker, Assigment<K, V> unblockParent, K keyToDelete) {

            //System.out.println(parent + " - " + this + " | " + Thread.currentThread().getName());

            int cmp = keyToDelete.compareTo(this.key);

            //NodeBlocker<K,V> blocker = new NodeBlocker<>();
            synchronized (blocker) {

                int re;
                AbstractNode<K, V> childNode;
                AbstractNode<K, V> min;
                if (cmp == 0) {
                    // delete this node
                    Node<K, V> oldRight;
                    do {
                        synchronized (this) {
                            if (this.left == null) {
                                if (this.right == null) {
                                    // delete this node - successor not needed
                                    unblockParent.assign(null); // unblockParent is referenceToDeleted
                                    return -1;
                                }
                                // delete this node - successor is right
                                unblockParent.assign(this.right); // unblockParent is referenceToDeleted
                                return -1;
                            }
                            if (this.right == null) {
                                // delete this node - successor is left
                                unblockParent.assign(this.left); // unblockParent is referenceToDeleted
                                return -1;
                            }


                            childNode = this.right;
                            this.right = blocker;

                            AbstractNode<K, V> finalChildNode = childNode;
                            // delete this node - new value is smallest (left) at right
                            min = childNode.deleteMinRight(
                                    blocker,
                                    // unblock deleted operation
                                    () -> {
                                        synchronized (this) {
                                            this.right = finalChildNode;
                                        }
                                    },
                                    // replace deleted node by min operation
                                    unblockParent, // unblockParent is referenceToDeleted
                                    this // deleted
                            );
                        }
                    } while (min == null);

                    while (min.rebalanceRight(blocker) == -1) {
                        // since we makeThisParentsChilds later this does not happen often
                        //System.out.println("try rebalanceRight delete min again " + Thread.currentThread());
                    }

                    unblockParent.assign(min);

                    return -1;
                }

                if (cmp < 0) {
                    synchronized (this) {
                        if (this.left == null) {
                            unblockParent.assign(this);
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.left;
                            this.left = blocker;
                        }
                        if (childNode == null) {
                            System.out.println("ooch 1");
                        }
                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.left = theSuccessor;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if (re == -1) {
                        while (this.rebalanceLeft(blocker) == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceLeft delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign(this);
                    return re;
                } else {
                    synchronized (this) {
                        if (this.right == null) {
                            unblockParent.assign(this);
                            return 0;
                        }
                    }
                    do {
                        synchronized (this) {
                            childNode = this.right;
                            this.right = blocker;
                        }
                        if (childNode == null) {
                            System.out.println("ooch 2");
                        }

                        re = childNode.deleteRecursiveNEW(
                                blocker,
                                (theSuccessor) -> {
                                    synchronized (this) {
                                        this.right = theSuccessor;
                                        this.recalculateHeightNEW();
                                    }
                                },
                                keyToDelete
                        );
                    } while (re == 1);
                    if (re == -1) {
                        while (this.rebalanceRight(blocker) == -1) {
                            // since we makeThisParentsChilds later this does not happen often
                            //System.out.println("try rebalanceRight delete again " + Thread.currentThread());
                        }
                    }
                    unblockParent.assign(this);
                    return re;
                }
            }
        }

        @Override
        Node<K, V> find(K keyToFind) {
            int cmp = keyToFind.compareTo(this.key);
            if (cmp < 0) {
                // go left
                Node<K, V> oldLeft = null;
                synchronized (this) {
                    if (this.left == null) {
                        return null;
                    }
                    if (this.left instanceof Node<K, V> thisLeftNode) {
                        oldLeft = thisLeftNode;
                    }
                }
                if (oldLeft == null) {
                    return null;// todo this.left might is a blocker
                } else {
                    return oldLeft.find(keyToFind);
                }
            }
            if (cmp > 0) {
                // go right
                Node<K, V> oldRight = null;
                synchronized (this) {
                    if (this.right == null) {
                        return null;
                    }
                    if (this.right instanceof Node<K, V> thisRightNode) {
                        oldRight = thisRightNode;
                    }
                }
                if (oldRight == null) {
                    return null;// todo this.left might is a blocker
                } else {
                    return oldRight.find(keyToFind);
                }
            }
            return this;
        }


        @Override
        int rebalanceLeft(NodeBlocker<K, V> blocker) {
            synchronized (this) {
                if (this.left == null) {
                    return 0;
                }
                if (this.left instanceof Node<K, V> thisleftNode &&
                        (this.right == null || this.right instanceof Node<K, V>)// this we need because we have to recalculateHeightAndReportChange
                ) {
                    synchronized (thisleftNode) {
                        this.left = blocker;

                        if (thisleftNode.left != null && thisleftNode.left instanceof NodeBlocker<K, V>) {
                            this.left = thisleftNode;
                            return -1;
                        }
                        if (thisleftNode.right != null && thisleftNode.right instanceof NodeBlocker<K, V>) {
                            this.left = thisleftNode;
                            return -1;
                        }

                        int oldHeight = this.height();
                        int childBalance = thisleftNode.balanceNEW();
                        if (childBalance >= -1 && childBalance <= 1) {
                            this.left = thisleftNode;
                            return this.recalculateHeightAndReportChange(oldHeight);
                        }
                        int re = rebalanceSTATIC(
                                this,
                                thisleftNode,
                                (child) -> {
                                    this.left = child;
                                }
                        );
                        if (this.left == blocker) {
                            this.left = thisleftNode;
                        }
                        if (re < 0) {
                            return re;
                        }

                        return this.recalculateHeightAndReportChange(oldHeight);
                    }
                } else {
                    return -1;
                }

            }
        }

        @Override
        public int rebalanceRight(NodeBlocker<K, V> blocker) {
            synchronized (this) {
                if (this.right == null) {
                    return 0;
                }
                if (this.right == null) {
                    System.err.println("upps");
                }
                if (this.right instanceof Node<K, V> thisrightNode &&
                        (this.left == null || this.left instanceof Node<K, V>) // this we need because we have to recalculateHeightAndReportChange
                ) {
                    synchronized (this.right) {
                        this.right = blocker;

                        if (thisrightNode.left != null && thisrightNode.left instanceof NodeBlocker<K, V>) {
                            this.right = thisrightNode;
                            return -1;
                        }
                        if (thisrightNode.right != null && thisrightNode.right instanceof NodeBlocker<K, V>) {
                            this.right = thisrightNode;
                            return -1;
                        }

                        int oldHeight = this.height();
                        int childBalance = thisrightNode.balanceNEW();
                        if (childBalance >= -1 && childBalance <= 1) {
                            this.right = thisrightNode;
                            return this.recalculateHeightAndReportChange(oldHeight);
                        }
                        int re = rebalanceSTATIC(
                                this,
                                thisrightNode,
                                (child) -> {
                                    this.right = child;
                                }
                        );
                        if (this.right == blocker) {
                            this.right = thisrightNode;
                        }
                        if (re < 0) {
                            return re;
                        }
                        return this.recalculateHeightAndReportChange(oldHeight);
                    }

                } else {
                    return -1;
                }

            }
        }

        static <K extends Comparable<K>, V> int rebalanceSTATICnew(Node<K, V> thiz, Assigment<K, V> assigment) {
            int thisBalance;
            synchronized (thiz) {
                if (thiz.left == null) {
                    if (thiz.right == null) {
                        thiz.height = 1;
                        return BALANCED;
                    }
                    while(true){
                        synchronized (thiz.right) {
                            if (thiz.right instanceof Node<K, V> thisrightNode) {
                                thisBalance = -thisrightNode.height;
                                if (thisBalance < -1) {
                                    return rebalanceSTATICnewRightHeavy(thiz, assigment, thisrightNode);
                                }
                                thiz.height = thisrightNode.height + 1;
                                return BALANCED;
                            }
                        }
                    }
                } else if (thiz.right == null) {
                    while (true){
                        synchronized (thiz.left) {
                            if (thiz.left instanceof Node<K, V> thisleftNode) {
                                thisBalance = thisleftNode.height;
                                if (thisBalance > 1) {
                                    return rebalanceSTATICnewLeftHeavy(thiz, assigment, thisleftNode);
                                }
                                thiz.height = thisleftNode.height + 1;
                                return BALANCED;
                            }
                        }
                    }
                } else {
                    while (true) {
                        synchronized (thiz.left) {
                            if (thiz.left instanceof Node<K, V> thisleftNode) {
                                while (true) {
                                    synchronized (thiz.right) {
                                        if (thiz.right instanceof Node<K, V> thisrightNode) {
                                            thisBalance = thisleftNode.height - thisrightNode.height;
                                            if (thisBalance > 1) {
                                                return rebalanceSTATICnewLeftHeavy(thiz, assigment, thisleftNode);
                                            } else if (thisBalance < -1) {
                                                return rebalanceSTATICnewRightHeavy(thiz, assigment, thisrightNode);
                                            }
                                            thiz.height = Math.max(thisleftNode.height, thisrightNode.height) + 1;
                                            return BALANCED;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> int rebalanceSTATICnewRightHeavy(Node<K, V> thiz, Assigment<K, V> assigment, Node<K, V> thisrightNode) {

            if (thisrightNode.left == null) {
                // right heavy
                AbstractNode<K, V> re = thiz.right;
                rotateLeftNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }

            loopleft: while (true) {
                if (thisrightNode.left instanceof Node<K, V> thisrightNodeleft) {
                    if (thisrightNode.right == null) {
                        // right left heavy
                        break;
                    } else {
                        while (true) {
                            if (thisrightNode.right instanceof Node<K, V> thisrightNoderight) {
                                if (thisrightNodeleft.height() - thisrightNoderight.height > 0) {
                                    // right left heavy
                                    break loopleft;
                                } else {
                                    // right heavy
                                    AbstractNode<K, V> re = thiz.right;
                                    rotateLeftNEW(thiz);
                                    assigment.assign(re);
                                    return OK_ROTATED;
                                }
                            } else {
                                synchronized (thisrightNode.right) {;}
                                continue;
                            }
                        }
                    }
                } else {
                    synchronized (thisrightNode.left) {;}
                    continue;
                }
            }

            // right left heavy
            synchronized (thisrightNode.left) {
                if (thisrightNode.left.right() != null) {
                    while (thisrightNode.left.right() instanceof NodeBlocker<K, V> b) {
                        //return RETRY;
                        synchronized (b) {;}
                    }
                }
                if (thisrightNode.left.left() != null) {
                    while (thisrightNode.left.left() instanceof NodeBlocker<K, V> b) {
                        //return RETRY;
                        synchronized (b) {;}
                    }
                }
                // rotate rightLeft
                AbstractNode<K, V> re = thisrightNode.left;
                rotateRightNEW(thisrightNode);
                thiz.right = re;
                rotateLeftNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }

        }

        private static <K extends Comparable<K>, V> int rebalanceSTATICnewLeftHeavy(Node<K, V> thiz, Assigment<K, V> assigment, Node<K, V> thisleftNode) {

            if (thisleftNode.right == null) {
                // left heavy
                AbstractNode<K, V> re = thiz.left;
                rotateRightNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }

            loopright: while (true) {
                if (thisleftNode.right instanceof Node<K, V> thisleftNoderight) {
                    if (thisleftNode.left == null) {
                        // left right heavy
                        break;
                    } else {
                        while (true) {
                            if (thisleftNode.left instanceof Node<K, V> thisleftNodeleft) {
                                if (thisleftNodeleft.height() - thisleftNoderight.height < 0) { // thiz.left.balanceNEW() < 0
                                    // left right heavy
                                    break loopright;
                                } else {
                                    // left heavy
                                    AbstractNode<K, V> re = thiz.left;
                                    rotateRightNEW(thiz);
                                    assigment.assign(re);
                                    return OK_ROTATED;
                                }
                            } else {
                                synchronized (thisleftNode.left) {;}
                                continue;
                            }
                        }
                    }
                } else {
                    synchronized (thisleftNode.right) {;}
                    continue;
                }
            }

            // left right heavy
            synchronized (thisleftNode.right) {
                if (thisleftNode.right.left() != null) {
                    while (thisleftNode.right.left() instanceof NodeBlocker<K, V> b) {
                        //return RETRY;
                        synchronized (b) {;}
                    }
                }
                if (thisleftNode.right.right() != null) {
                    while (thisleftNode.right.right() instanceof NodeBlocker<K, V> b) {
                        //return RETRY;
                        synchronized (b) {;}
                    }
                }
                // rotate leftRight
                AbstractNode<K, V> re = thisleftNode.right;
                rotateLeftNEW(thisleftNode);
                thiz.left = re;
                rotateRightNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }

        }

        private static <K extends Comparable<K>, V> int rebalanceSTATICnewLeftHeavyOld(Node<K, V> thiz, Assigment<K, V> assigment, Node<K, V> thisleftNode) {
            // left heavy
            if (thisleftNode.left instanceof NodeBlocker<K, V>) {
                return RETRY;
            }
            if (thisleftNode.right instanceof NodeBlocker<K, V>) {
                return RETRY;
            }//
            if (thiz.left.balanceNEW() < 0) {
                if (thisleftNode.right == null) {
                    System.out.println("why is this?");
                }
                // left right heavy
                synchronized (thisleftNode.right) {
                    if (thisleftNode.right.left() != null && thisleftNode.right.left() instanceof NodeBlocker<K, V>) {
                        return RETRY;
                    }
                    if (thisleftNode.right.right() != null && thisleftNode.right.right() instanceof NodeBlocker<K, V>) {
                        return RETRY;
                    }
                    // rotate leftRight
                    AbstractNode<K, V> re = thisleftNode.right;
                    rotateLeftNEW(thisleftNode);
                    thiz.left = re;
                    rotateRightNEW(thiz);
                    assigment.assign(re);
                    return OK_ROTATED;
                }
            } else {
                AbstractNode<K, V> re = thiz.left;
                rotateRightNEW(thiz);
                assigment.assign(re);
                return OK_ROTATED;
            }
        }

        private static <K extends Comparable<K>, V> int rebalanceSTATIC(Object xparent, Node<K, V> thiz, Assigment<K, V> assigment) {
            //while (true) {
            int thisBalance = thiz.balanceNEW();
            if (thisBalance > 1) {
                // left heavy
                if (thiz.left instanceof Node<K, V> thisleftNode) {
                    synchronized (thiz.left) {
                        if (thiz.balanceNEW() > 1) {
                            if (thisleftNode.left instanceof NodeBlocker<K, V>) {
                                return -1;
                            }
                            if (thisleftNode.right instanceof NodeBlocker<K, V>) {
                                return -1;
                            }
                            if (thiz.left.balanceNEW() < 0) {
                                if (thisleftNode.right == null) {
                                    System.out.println("why is this?");
                                }
                                // left right heavy
                                synchronized (thisleftNode.right) {
                                    if (thisleftNode.right.left() != null && thisleftNode.right.left() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    if (thisleftNode.right.right() != null && thisleftNode.right.right() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }

                                    // rotate leftRight
                                    AbstractNode<K, V> re = thisleftNode.right;
                                    rotateLeftNEW(thisleftNode);
                                    thiz.left = re;
                                    rotateRightNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            } else {
                                AbstractNode<K, V> re = thiz.left;
                                rotateRightNEW(thiz);
                                assigment.assign(re);
                                return 1;// re;
                            }
                        }
                        return 0;// thiz;
                    }
                } else {
                    return -1;
                }

            } else if (thisBalance < -1) {
                // right heavy
                if (thiz.right instanceof Node<K, V> thisrightNode) {
                    synchronized (thiz.right) {
                        if (thisrightNode.right instanceof NodeBlocker<K, V>) {
                            return -1;
                        }
                        if (thisrightNode.left instanceof NodeBlocker<K, V>) {
                            return -1;
                        }
                        if (thiz.balanceNEW() < -1) {
                            if (thiz.right.balanceNEW() > 0) {
                                if (thisrightNode.left == null) {
                                    System.out.println("why is this?");
                                }
                                // right left heavy
                                synchronized (thisrightNode.left) {
                                    if (thisrightNode.left.right() != null && thisrightNode.left.right() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    if (thisrightNode.left.left() != null && thisrightNode.left.left() instanceof NodeBlocker<K, V>) {
                                        return -1;
                                    }
                                    // rotate rightLeft
                                    AbstractNode<K, V> re = thisrightNode.left;
                                    rotateRightNEW(thisrightNode);
                                    thiz.right = re;
                                    rotateLeftNEW(thiz);
                                    assigment.assign(re);
                                    return 1;// re;
                                }
                            } else {
                                AbstractNode<K, V> re = thiz.right;
                                rotateLeftNEW(thiz);
                                assigment.assign(re);
                                return 1;// re;
                            }
                        }
                        return 0;// thiz;
                    }
                } else {
                    return -1;
                }
            }
            return 0;// thiz;

            //}
        }

        /**
         * Left rotation returns the new root r
         *
         * <pre>
         *     this                r
         *     /  \              /  \
         *    x    r    ==>   this   y
         *        / \         /  \
         *      rl   y       x    rl
         * </pre>
         */
        public static <K extends Comparable<K>, V> void rotateLeftNEW(Node<K, V> thiz) {
            if (thiz.right instanceof Node<K, V> r) {

                if (r.left != null && !(r.left instanceof Node<K, V>)) {
                    System.err.println("geht ja gar nicht b " + r.left);
                }
                thiz.right = r.left;
                r.left = thiz;

                thiz.height = Math.max(thiz.left == null ? 0 : thiz.left.height(), thiz.right == null ? 0 : thiz.right.height()) + 1;
                //thiz.recalculateHeightNEW();

                r.height = Math.max(r.left == null ? 0 : r.left.height(), r.right == null ? 0 : r.right.height()) + 1;
                //r.recalculateHeightNEW();

            } else {
                System.err.println("geht ja gar nicht a");
            }

        }

        /**
         * Right rotation returns the new root l
         *
         * <pre>
         *         this                l
         *         /  \               / \
         *        l    y     ==>     x  this
         *       / \                    /  \
         *      x   lr                lr    y
         * </pre>
         */
        public static <K extends Comparable<K>, V> void rotateRightNEW(Node<K, V> thiz) {

            if (thiz.left instanceof Node<K, V> l) {

                if (l.right != null && !(l.right instanceof Node<K, V>)) {
                    System.err.println("geht ja gar nicht 2 " + l.right);
                }
                thiz.left = l.right;

                l.right = thiz;
                //thiz.height = thiz.height - 1; // this does not work
                thiz.recalculateHeightNEW();
                //l.height = l.height + 1; // this does not work
                l.recalculateHeightNEW();

            } else {
                System.err.println("geht ja gar nicht 1");
            }

        }


////////////////////////////////////////////////////
    }

    static abstract class AbstractNode<K extends Comparable<K>, V> implements Entry<K, V> {

        private Thread lockOwner;
        private int lockDepth;

        final K key;
        volatile V value;

        abstract AbstractNode<K, V> deleteMinRight(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Assigment<K, V> referenceToDeleted, Node<K, V> deleted);

        public abstract int insertRecursiveNEW2(//String path,
                                                NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate);

        public abstract int compareThisKeyTo(K keyToInsert);

        public abstract int insertRecursiveNEW(NodeBlocker<K, V> blocker, Operation makeParentGrantParentsChild, Operation makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate);
        //public abstract int insertRecursiveNEW(NodeBlocker<K, V> blocker, Operation makeThisParentsChilds, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate);

        abstract AbstractNode<K, V> deleteMinLeft(NodeBlocker<K, V> blockerFromParent, Operation unblockParent, Operation unblockDeleted, Assigment<K, V> referenceToDeleted, Node<K, V> deleted, Node<K, V> parentOfMin);

        public abstract int height();

        public volatile boolean blockerDone = false;

        private AbstractNode(K key, V value) {
            this.key = key;
            this.value = value;

        }

        public synchronized void waitForMe() {
            System.out.println("this should never be called");
        }

        private void validateNode() {

            AbstractNode<K, V> left;
            AbstractNode<K, V> right;
            K key;

            left = this.left();
            right = this.right();
            key = this.key;

            if (left != null && key.compareTo(left.key) <= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
            }
            if (right != null && key.compareTo(right.key) >= 0) {
                throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
            }

            return;
        }

        int validateNode(K min, K max, boolean skipBalance) {
            try {
                AbstractNode<K, V> node = this;

                if (node instanceof NodeBlocker<K, V> blocker) {
                    return blocker.height;
                }

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();

                boolean skipBalanceChilds = false;
                if (left instanceof NodeBlocker<K, V>) {
                    System.err.println("found blocker: left of Key " + key + " ");
                    skipBalanceChilds = true;
                }
                if (right instanceof NodeBlocker<K, V>) {
                    System.err.println("found blocker: right of Key " + key + " ");
                    skipBalanceChilds = true;
                }

                if (left != null && key != null && !(left instanceof NodeBlocker<K, V>) && left.compareThisKeyTo(key) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && key != null && !(right instanceof NodeBlocker<K, V>) && right.compareThisKeyTo(key) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }

                int leftHeight = left != null ? left.validateNode(min, key, false) : 0;
                int rightHeight = right != null ? right.validateNode(key, max, false) : 0;
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (!skipBalanceChilds && diff > 1) {
                    System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalanceChilds && calculatedHeight != storedHeight) {
                    System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                }

                int leftHeightS = left != null ? left.height() : 0;
                int rightHeightS = right != null ? right.height() : 0;
                int calculatedHeightS = Math.max(leftHeightS, rightHeightS) + 1;
                int diffS = Math.abs(leftHeightS - rightHeightS);
                if (!skipBalance && diffS > 1) {
                    System.err.println("2 AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalance && calculatedHeightS != storedHeight) {
                    System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                }

                return skipBalanceChilds ? storedHeight : calculatedHeight;
            } catch (Exception e) {
                System.err.println("schau an " + e.getMessage());
                throw e;
            }
        }


        abstract AbstractNode<K, V> right();

        abstract AbstractNode<K, V> left();


        int recalculateHeightAndReportChange(int oldHeight) {
            this.recalculateHeightNEW();
            return oldHeight == this.height() ? 0 : 1;
        }


        @Override
        public K key() {
            return this.key;
        }

        @Override
        public V value() {
            return this.value;
        }

        @Override
        public AbstractNode<K, V> n() {
            return this;
        }

        abstract int balanceNEW();

        public abstract int deleteRecursiveNEW(NodeBlocker<K, V> blockerFromParent, Assigment<K, V> makeThisParentsChilds, K keyToDelete);

        abstract void recalculateHeightNEW();


        abstract Node<K, V> find(K keyToFind);


        abstract int rebalanceLeft(NodeBlocker<K, V> blocker);

        protected abstract int rebalanceRight(NodeBlocker<K, V> blocker);
    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree2mfr2.Entry<K, V> entry) {
            EntryChainItem<K, V> newEntry = new EntryChainItem<>(entry);
            if (this.first == null) {
                this.first = newEntry;
            } else {
                this.last.next = newEntry;
            }
            this.last = newEntry;
            this.size++;
        }

        private int size() {
            return this.size;
        }

        @Override
        public java.util.Iterator<AvlTree2mfr2.Entry<K, V>> iterator() {
            return new java.util.Iterator<>() {

                private EntryChainItem<K, V> next = AvlTree2mfr2.EntryChain.this.first;

                @Override
                public boolean hasNext() {
                    return this.next != null;
                }

                @Override
                public AvlTree2mfr2.Entry<K, V> next() {
                    if (this.next == null) {
                        return null;
                    }
                    AvlTree2mfr2.Entry<K, V> result = this.next.entry;
                    this.next = this.next.next;
                    return result;
                }

            };
        }

    }

    private static final class EntryChainItem<K extends Comparable<K>, V> {

        private final AvlTree2mfr2.Entry<K, V> entry;
        private EntryChainItem<K, V> next;

        private EntryChainItem(AvlTree2mfr2.Entry<K, V> entry) {
            this.entry = entry;
        }

    }


/*
    private static <K extends Comparable<K>, V> void rebalancePath(Path<K, V> path) {
        for (PathEntry<K, V> current = path.head; current != null; current = current.next) {
            rebalanceAt(current.node);
        }
    }

    private static <K extends Comparable<K>, V> void rebalanceAt(Node<K, V> node) {
        node.lockNode();
        try {
            node.recalculateHeightLocked();
            int balance = node.balanceLocked();

            if (balance > 1) {
                Node<K, V> left = node.left;
                if (left == null) {
                    return;
                }
                left.lockNode();
                try {
                    if (node.left != left) {
                        return;
                    }
                    left.recalculateHeightLocked();
                    if (left.balanceLocked() < 0) {
                        Node<K, V> leftRight = left.right;
                        if (leftRight != null) {
                            leftRight.lockNode();
                            try {
                                if (left.right == leftRight) {
                                    rotateLeftLocked(left, leftRight);
                                }
                            }
                            finally {
                                leftRight.unlockNode();
                            }
                        }
                    }
                    if (node.left == left) {
                        rotateRightLocked(node, left);
                    }
                }
                finally {
                    left.unlockNode();
                }
                return;
            }

            if (balance < -1) {
                Node<K, V> right = node.right;
                if (right == null) {
                    return;
                }
                right.lockNode();
                try {
                    if (node.right != right) {
                        return;
                    }
                    right.recalculateHeightLocked();
                    if (right.balanceLocked() > 0) {
                        Node<K, V> rightLeft = right.left;
                        if (rightLeft != null) {
                            rightLeft.lockNode();
                            try {
                                if (right.left == rightLeft) {
                                    rotateRightLocked(right, rightLeft);
                                }
                            }
                            finally {
                                rightLeft.unlockNode();
                            }
                        }
                    }
                    if (node.right == right) {
                        rotateLeftLocked(node, right);
                    }
                }
                finally {
                    right.unlockNode();
                }
            }
        }
        finally {
            node.unlockNode();
        }
    }
*/


    /**
     * Left rotation without replacing the subtree root object.
     *
     * <pre>
     *        x                 y-content in x
     *       / \                /           \
     *      A   y     ==>      x-content     C
     *         / \            /         \
     *        B   C          A           B
     * </pre>

     private static <K extends Comparable<K>, V> void xrotateLeftLocked(Node<K, V> upper, Node<K, V> lowerRight) {
     if (upper.right != lowerRight) {
     return;
     }

     K oldUpperKey = upper.key;
     V oldUpperValue = upper.value;
     Node<K, V> oldUpperLeft = upper.left;
     Node<K, V> lowerLeft = lowerRight.left;
     Node<K, V> lowerRightRight = lowerRight.right;

     upper.key = lowerRight.key;
     upper.value = lowerRight.value;
     upper.left = lowerRight;
     upper.right = lowerRightRight;

     lowerRight.key = oldUpperKey;
     lowerRight.value = oldUpperValue;
     lowerRight.left = oldUpperLeft;
     lowerRight.right = lowerLeft;

     lowerRight.recalculateHeightLocked();
     upper.recalculateHeightLocked();
     }*/

    /**
     * Right rotation without replacing the subtree root object.
     * <p>
     * private static <K extends Comparable<K>, V> void rotateRightLocked(Node<K, V> upper, Node<K, V> lowerLeft) {
     * if (upper.left != lowerLeft) {
     * return;
     * }
     * <p>
     * K oldUpperKey = upper.key;
     * V oldUpperValue = upper.value;
     * Node<K, V> lowerLeftLeft = lowerLeft.left;
     * Node<K, V> lowerRight = lowerLeft.right;
     * Node<K, V> oldUpperRight = upper.right;
     * <p>
     * upper.key = lowerLeft.key;
     * upper.value = lowerLeft.value;
     * upper.left = lowerLeftLeft;
     * upper.right = lowerLeft;
     * <p>
     * lowerLeft.key = oldUpperKey;
     * lowerLeft.value = oldUpperValue;
     * lowerLeft.left = lowerRight;
     * lowerLeft.right = oldUpperRight;
     * <p>
     * lowerLeft.recalculateHeightLocked();
     * upper.recalculateHeightLocked();
     * }
     */

    @FunctionalInterface
    interface TreeOperation<K extends Comparable<K>, V> {
        void execute(AbstractTree<K, V> tree, AbstractNode<K, V> root);
    }

    @FunctionalInterface
    interface Operation {
        void execute();
    }

    @FunctionalInterface
    interface OperationInt {
        int execute();
    }

    @FunctionalInterface
    interface Assigment<K extends Comparable<K>, V> {
        void assign(AbstractNode<K, V> newNode);
    }

    @FunctionalInterface
    interface Assigment2<K extends Comparable<K>, V> {
        void assign(Node<K, V> newNode);
    }


    @FunctionalInterface
    interface Child<K extends Comparable<K>, V> {
        void set();
    }

    static class RootRoot<K extends Comparable<K>, V> extends Node<K, V>{
        private RootRoot(AbstractNode<K, V> left, K key, V value, AbstractNode<K, V> right, int height) {
            super(left, key, value, right, height);
        }

        //public int insertRecursiveNEW2(String path, NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

        //    return 0;
        //}

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 1;
        }
    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Object rotationLock = new Object();
        //private volatile AbstractNode<K, V> root;
        private volatile RootRoot<K, V> rootroot = new RootRoot(null, null, null, null, 0);

        AbstractNode<K, V> getRoot() {
            return this.rootroot.right;
        }

        synchronized void executeOperation(TreeOperation<K, V> operation) {
            if (this.rootroot.right != null) {
                operation.execute(this, this.rootroot.right);
            }
        }

        // Utility functions for traversal
        void preOrder(AbstractNode<K, V> node) {
            if (node != null) {
                System.out.print(node.key + " ");
                preOrder(node.left());
                preOrder(node.right());
            }
        }

        void inOrder(AbstractNode<K, V> node) {
            if (node != null) {
                inOrder(node.left());
                System.out.print(node.key + " ");
                inOrder(node.right());
            }
        }

        void reverseOrder(AbstractNode<K, V> node) {
            if (node != null) {
                reverseOrder(node.right());
                System.out.print(node.key + " ");
                reverseOrder(node.left());
            }
        }

        void postOrder(AbstractNode<K, V> node) {
            if (node != null) {
                postOrder(node.left());
                postOrder(node.right());
                System.out.print(node.key + " ");
            }
        }

        synchronized void synchron(Operation operation) {
            operation.execute();
        }

        abstract Node<K, V> create(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory);



        // NodeBlocker<K,V> blocker,


        public int insertRecursiveNEW(String path, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            NodeBlocker<K, V> blocker = new NodeBlocker<>(valueFactory);
            int re = this.rootroot.insertRecursiveNEW2(//path + "+X",
                    blocker, () -> {
                synchronized (this) {
                    return -3;
                }
            }, keyToInsert, valueFactory, valueUpdate);
            return 0;
        }

        public int deleteRecursiveNEW(K keyToDelete) {
            NodeBlocker<K, V> blocker = new NodeBlocker<>(keyToDelete);
            this.rootroot.deleteRecursiveNEW(blocker, (theSuccessor) -> {
                synchronized (this) {
                    ;
                }
            }, keyToDelete);
            return 0;
        }





        public V findInTree(K keyToFind) {
            if (keyToFind == null) {
                return null;
            }
            AbstractNode<K, V> current = this.rootroot.right;
            int retryCount = 0;
            while (current instanceof NodeBlocker<K, V> blocker) {
                pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                blocker.waitForMe();
                synchronized (this) {
                    current = this.rootroot.right;
                }
            }
            while (current != null) {
                //Node<K, V> locked = current;
                int cmp;
                synchronized (current) {
                    cmp = keyToFind.compareTo(current.key);
                    if (cmp == 0) {
                        return current.value;
                    }
                }

                if (cmp < 0) {
                    AbstractNode<K, V> newcurrent = current.left();
                    retryCount = 0;
                    while (newcurrent instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            newcurrent = current.left();
                        }
                    }
                    current = newcurrent;
                } else {
                    AbstractNode<K, V> newcurrent = current.right();
                    retryCount = 0;
                    while (newcurrent instanceof NodeBlocker<K, V> blocker) {
                        pauseAfterBlockedRebalanceRetryRead(++retryCount, blocker);
//                        blocker.waitForMe();
                        synchronized (current) {
                            newcurrent = current.right();
                        }
                    }
                    current = newcurrent;
                }
            }
            return null;
        }

        EntryChain<K, V> snapshotEntries() {
            EntryChain<K, V> entries = new EntryChain<>();
            inOrder("x", this.rootroot.right, entries);
            return entries;
        }

        private void inOrder(String leftRight, AbstractNode<K, V> node, EntryChain<K, V> entries) {
            if (node == null) {
                return;
            }

            AbstractNode<K, V> left;
            AbstractNode<K, V> right;
            K key;
            V value;
            left = node.left();
            right = node.right();
            key = node.key;
            value = node.value;

            inOrder("l", left, entries);
            entries.add(new SnapshotEntry<>(key, value, node));
            inOrder("r", right, entries);
        }

        static <K extends Comparable<K>, V> AbstractNode<K, V> inOrder(AbstractNode<K, V> node, K stopAtKey, Consumer<AbstractNode<K, V>> consumer) {
            if (node == null) {
                return null;
            }
            if (node.key.equals(stopAtKey)) {
                consumer.accept(node);
                return node;
            }
            AbstractNode<K, V> re = inOrder(node.left(), stopAtKey, consumer);
            if (re != null) {
                return re;
            }
            return inOrder(node.right(), stopAtKey, consumer);
        }

        int validateTree() {
            if (this.rootroot.right instanceof NodeBlocker<K, V>) {
                throw new RuntimeException("found blocker root");
            }
            return validateNode(this.rootroot.right, null, null);
        }


        private int validateNode(AbstractNode<K, V> node, K min, K max) {
            try {
                if (node == null) {
                    return 0;
                }
                if (node instanceof NodeBlocker<K, V> blocker) {
                    throw new RuntimeException("found blocker");
                }

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();


                if (left != null && left.key != null && key.compareTo(left.key) <= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && right.key != null && key.compareTo(right.key) >= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    throw new RuntimeException("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }
                int leftHeightN = left != null ? left.height() : 0;
                int rightHeightN =  right != null ? right.height() : 0;

                int leftHeight = validateNode(left, min, key);
                int rightHeight = validateNode(right, key, max);
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (calculatedHeight != storedHeight) {
                    throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " -> Linke Höhe = " + leftHeight + " (" + leftHeightN + "), Rechte Höhe = " + rightHeight + " (" + rightHeightN + ")");
                }
                if (diff > 1) {
                    throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + "(" + node.height() + ") : Linke Höhe = " + leftHeight + " (" + leftHeightN + "), Rechte Höhe = " + rightHeight + " (" + rightHeightN + ")");
                }

                return calculatedHeight;
            } catch (Exception e) {
                throw e;
            }
        }

        int size() {
            return snapshotEntries().size();
        }

    }

    private static class ReverseNodeIterator<K extends Comparable<K>, V> extends AbstractNodeIterator<K, V> {

        ReverseNodeIterator(AbstractNode<K, V> root) {
            pushRight(root);
        }

        private void pushRight(AbstractNode<K, V> node) {
            while (node != null) {
                super.stack = new LinkedListEntry<>(node, super.stack);
                node = node.right();
            }
        }

        /**
         * Returns the next node in reverse in-order traversal and advances the iterator.
         *
         * <p>If the iterator has no more elements this method returns {@code null}
         * (the implementation does not throw {@code NoSuchElementException}).
         *
         * <p>The returned value is the internal {@code AbstractNode<K,V>} representing
         * the next element; callers can use {@code key()} and {@code value()} on the
         * returned node. The iterator's internal stack is advanced so subsequent calls
         * continue the reverse traversal.
         *
         * <p>Note: the result reflects the iterator's state at the time of the call
         * and may become invalid if the underlying tree is modified concurrently.
         *
         * @return the next {@code AbstractNode<K,V>} in descending (reverse in-order) order, or {@code null} if none
         */
        public AbstractNode<K, V> nextNode() {
            if (!hasNext()) {
                //throw new NoSuchElementException();
                return null;
            }
            AbstractNode<K, V> node = super.stack.value;
            super.stack = super.stack.next;
            pushRight(node.left());
            return node;
        }

    }

    private static abstract class AbstractNodeIterator<K extends Comparable<K>, V> {

        private LinkedListEntry<K, V> stack;

        AbstractNodeIterator() {
        }

        /**
         * Returns {@code true} if the reverse-order iterator has more elements to yield.
         *
         * <p>This method inspects the iterator's internal stack to determine whether
         * there are remaining nodes to traverse in reverse in-order sequence.
         *
         * <p>Note: the result reflects the iterator's current state and may change if
         * the underlying tree is modified concurrently. The iterator's methods are not
         * safe for concurrent modification without external synchronization.
         *
         * @return {@code true} if there is at least one more element available, {@code false} otherwise
         */
        public final boolean hasNext() {
            return this.stack != null;
        }

    }

    record LinkedListEntry<K extends Comparable<K>, V>(
            AbstractNode<K, V> value,
            LinkedListEntry<K, V> next
    ) {
    }

    /**
     * Iterator over set elements in descending order.
     *
     * @param <K> element type
     */
    public static class ReverseSetIterator<K extends Comparable<K>> extends ReverseNodeIterator<K, K> implements Iterator<K> {

        ReverseSetIterator(AbstractNode<K, K> root) {
            super(root);
        }

        /**
         * Returns the next key in descending order.
         *
         * @return the next key
         */
        @Override
        public K next() {
            AbstractNode<K, K> node = super.nextNode();
            return node.key;
        }
    }

    public static final class Set<K extends Comparable<K>> extends AvlTree2mfr2.AbstractTree<K, K> implements Iterable<K> {

        public Set() {
        }

        public void insertIntoTree(K keyToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.insertRecursiveNEW("?", keyToInsert, () -> keyToInsert, existing -> existing);
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }

        @Override
        Node<K, K> create(K keyToInsert, AvlTree2mfr2.ValueFactory<K> valueFactory) {
            return new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
        }

        /**
         * Returns an iterator that iterates over the elements in descending (reverse in-order) order.
         *
         * @return an iterator for reverse-order traversal of keys
         */
        public Iterator<K> reverseIterator() {
            return new ReverseSetIterator<>(this.getRoot());
        }

        public Iterable<K> reverseIterable() {
            return () -> new ReverseSetIterator<>(this.getRoot());
        }

        @Override
        public java.util.Iterator<K> iterator() {
            java.util.Iterator<AvlTree2mfr2.Entry<K, K>> entries = super.snapshotEntries().iterator();
            return new java.util.Iterator<>() {

                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    AvlTree2mfr2.Entry<K, K> entry = entries.next();
                    if (entry == null) {
                        return null;
                    }
                    return entry.key();
                }

            };
        }

    }

    public static final class Map<K extends Comparable<K>, V> extends AvlTree2mfr2.AbstractTree<K, V> implements Iterable<AvlTree2mfr2.Entry<K, V>> {

        public Map() {
        }

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> valueToInsert, existing -> valueToInsert);
            super.insertRecursiveNEW("?", keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory, AvlTree2mfr2.ValueUpdate<V> valueUpdate) {
            if (keyToInsert == null) {
                return;
            }
            //super.xinsertNEW(keyToInsert, valueFactory, valueUpdate);
            super.insertRecursiveNEW("?", keyToInsert, valueFactory, valueUpdate);
        }

        public void deleteFromTree(K keyToDelete) {
            if (keyToDelete == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> keyToInsert, existing -> existing);
            super.deleteRecursiveNEW(keyToDelete);
        }

        @Override
        Node<K, V> create(K keyToInsert, AvlTree2mfr2.ValueFactory<V> valueFactory) {
            return new Node<>(null, keyToInsert, valueFactory.create(), null, 1);
        }

        @Override
        public java.util.Iterator<AvlTree2mfr2.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

        /**
         * Returns an iterable that iterates over the map entries in descending (reverse in-order) key order.
         *
         * @return an iterable for reverse-order traversal of entries
         */
        public Iterable<AvlTree2mfr2.Entry<K, V>> reverseIterable() {
            return () -> new ReverseMapIterator<>(this.getRoot());
        }

    }

    /**
     * Iterator over map entries in descending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class ReverseMapIterator<K extends Comparable<K>, V> extends ReverseNodeIterator<K, V> implements Iterator<AvlTree2mfr2.Entry<K, V>> {

        ReverseMapIterator(AbstractNode<K, V> root) {
            super(root);
        }

        /**
         * Returns the next map entry (key/value pair) in descending key order.
         *
         * @return the next entry
         */
        @Override
        public AvlTree2mfr2.Entry<K, V> next() {
            return super.nextNode();
        }
    }


}





