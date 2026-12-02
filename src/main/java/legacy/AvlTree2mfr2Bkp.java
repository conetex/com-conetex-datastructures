package org.conetex.runtime.instrument.collection;

import legacy.AvlTree1;

import java.util.Iterator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/*
next:

rotate+balance ist atomar.
es werden alle syncs vorher erworben. von oben nach unten (+ von links nach rechts ?)
es gibt kein retry

insert ist atomar und hat prio vor rotate+balance
warte mit rotate so lange, bis niemand mehr inserted (setze also eine sperre bei insert - es darf nicht rotiert werden)
insert first
repair on next level muss warte auf insert.

*/


/**
 * Experimental AVL tree implementation that keeps node identities stable.
 *
 * <p>The important difference to {@link AvlTree1} is that rotations do not build
 * replacement subtrees. A rotation keeps the upper node object as the root of
 * the rotated subtree and swaps/distributes the content between the two nodes
 * involved in the edge rotation. Therefore a parent pointer, including the tree
 * root pointer, does not need to be committed after a rotation.</p>
 */
public final class AvlTree2mfr2Bkp {

    public interface ValueFactory<V> {
        V create();
    }

    public interface ValueUpdate<V> {
        V update(V existingValue);
    }

    public interface Entry<K extends Comparable<K>, V> extends AvlTree1.Entry<K, V> {
        K key();

        V value();

        AbstractNode<K, V> n();
    }

    private record SnapshotEntry<K extends Comparable<K>, V>(K key, V value,
                                                             AbstractNode<K, V> n) implements Entry<K, V> {
    }

    public static class MapNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapNode(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int heigh) {
            super(parent, left, key, value, right, heigh);
        }

    }

    public static class MapLeafNode<K extends Comparable<K>, V> extends Node<K, V> {

        MapLeafNode(Node<K, V> parent, K key, V value) {
            super(parent, null, key, value, null, 1);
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

        volatile Node<K, V> left;
        volatile Node<K, V> right;
        volatile AbstractNode<K, V> parent;
        volatile boolean blockedByRepair = false;
        //volatile int blockedByInsert = 0;

        private static final AtomicInteger globalCounter = new AtomicInteger(0);
        private final int created = globalCounter.incrementAndGet();

        private final AtomicInteger blockedByInsert = new AtomicInteger(0);
        private final ReentrantReadWriteLock nodeLock = new ReentrantReadWriteLock();

        private void lockRead() {
            this.nodeLock.readLock().lock();
        }

        private void unlockRead() {
            this.nodeLock.readLock().unlock();
        }

        private boolean isLockWrite() {
            return this.nodeLock.writeLock().isHeldByCurrentThread();
        }

        private void lockWrite() {
            this.nodeLock.writeLock().lock();
        }

        private boolean tryLockWrite() {
            return this.nodeLock.writeLock().tryLock();
        }

        private boolean tryLockRead() {
            return this.nodeLock.readLock().tryLock();
        }

        private void unlockWrite() {
            this.nodeLock.writeLock().unlock();
        }

        private static int heightOf(Node<?, ?> node) {
            return node == null ? 0 : node.height;
        }

        private static void retryBackoff(int retryCount) {
            if ((retryCount & 63) == 0) {
                Thread.yield();
            }
            else {
                Thread.onSpinWait();
            }
        }

        void recalculateHeightLocked() {
            this.height = Math.max(heightOf(this.left), heightOf(this.right)) + 1;
        }

        public void passLockedForInsertBarrier() {
            /*
            int retryCount = 0;
            while (this.blockedByInsert.get() > 0) {
                retryCount++;
                //if ((retryCount & 63) == 0) {
                if ((retryCount & 31) == 0) {
                    Thread.yield();
                }
                Thread.onSpinWait();
            }
            */
        }

        protected void lockForInsert() {
            this.blockedByInsert.incrementAndGet();
        }

        protected void unlockForInsert() {
            if(this.blockedByInsert.get() > 0){
                this.blockedByInsert.decrementAndGet();
            }
            else {
                System.out.println("we unlock blockedByInsert to much!!!");
            }
        }


        private Node(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(key, value);
            this.parent = parent;
            this.left = left;
            if(left != null) {
                left.parent = this;
            }
            this.right = right;
            if(right != null) {
                right.parent = this;
            }
            this.height = height;
        }

        public static int BALANCED = 1;
        public static int OK_ROTATED = 4;                      // 0 we have done our job

        private enum LocalRebalanceStatus {
            ROTATED,
            BALANCED,
            BALANCED_HEIGHT_NOT_CHANGED
        }


        @Override
        public boolean insertRecursiveNEW3(Node<K, V> parent, OperationInt makeThisParentsChild,
                                           K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            int cmp = //this.compareThisKeyTo(keyToInsert);//
                    this.key == null ? 1 : keyToInsert.compareTo(this.key);


            if (this.blockedByRepair) {
                this.unlockForInsert();
                synchronized (this) { // WAIT TILL REPAIR IS DONE THEN
                    return false;     // RETRY INSERT
                }
            }

            if (cmp < 0) {
                int retryCount = 0;
                while (true) {
                    Node<K, V> thisleft = null;
                    this.unlockForInsert();
                    if (this.blockedByRepair) {
                        synchronized (this) { // WAIT TILL REPAIR IS DONE THEN
                            return false;     // RETRY INSERT
                        }
                    }
                    synchronized (this) {
                        if(this.parent != parent){
                            return false; // RETRY INSERT
                        }
                        if (this.left == null) {
                            if (this.right == null) {
                                this.left = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                // NEW_ALONE ==> repair
                            }
                            else {
                                this.left = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                return true; // OK_NEW_SIBLING_NOT_HIGHER
                            }
                        }
                        else {
                            thisleft = this.left;
                            thisleft.lockForInsert();
                        }
                    }
                    if(thisleft == null) {
                        if (
                                !this.isOverRoot()
                        ) {
                            repair(this); // heightChanged delegate to parent
                        }
                        else {
                            //System.out.println("do not repair");
                        }
                        return true; // NEW_ALONE
                    }
                    else if (this.parent != parent || this.blockedByRepair) {
                        thisleft.unlockForInsert();
                        return false; // RETRY INSERT
                    }
                    else if(!thisleft.blockedByRepair ) {
                        if (
                                thisleft.insertRecursiveNEW3(this, () -> {
                                    return -3;
                                }, keyToInsert, valueFactory, valueUpdate)
                        ) {
                            return true;
                        }
                    }
                    else{
                        thisleft.unlockForInsert();
                    }
                    this.lockForInsert();
                    // continue
                }
            }

            if (cmp > 0) {

                int retryCount = 0;
                while (true) {
                    Node<K, V> thisright = null;
                    this.unlockForInsert();
                    if (this.blockedByRepair) {
                        synchronized (this) { // WAIT TILL REPAIR IS DONE THEN
                            return false;     // RETRY INSERT
                        }
                    }
                    synchronized (this) {
                        if(this.parent != parent){
                            return false; // RETRY INSERT
                        }
                        if (this.right == null) {
                            if (this.left == null) {
                                this.right = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                this.height = 2;
                                // NEW_ALONE ==> repair
                            }
                            else {
                                this.right = new Node<>(this, null, keyToInsert, valueFactory.create(), null, 1);
                                return true; // OK_NEW_SIBLING_NOT_HIGHER
                            }
                        }
                        else {
                            thisright = this.right;
                            thisright.lockForInsert();
                            // insert into child
                        }
                    }
                    if(thisright == null) {
                        if (
                                !this.isOverRoot()
                        ) {
                            repair( this); // heightChanged delegate to parent
                        }
                        else{
                            System.out.println("do not repair");
                        }
                        return true; // NEW_ALONE
                    }
                    else if (this.parent != parent || this.blockedByRepair) {
                        thisright.unlockForInsert();
                        return false; // RETRY INSERT
                    }
                    else if(!thisright.blockedByRepair){
                        if (
                                thisright.insertRecursiveNEW3( this, () -> {
                                    return -3;
                                }, keyToInsert, valueFactory, valueUpdate)
                        ) {
                                return true;
                        }
                    }
                    else{
                        thisright.unlockForInsert();
                    }
                    this.lockForInsert();
                    // continue
                }
            }

            synchronized (this) {
                this.value = valueUpdate.update(this.value);
                return true; // OK_UPDATE
            }

        }



        public static <K extends Comparable<K>, V> void repair(Node<K, V> thizChild){

            int lint = 0;
            int retryAccessParentCount = 0;
            nodeHierarchyLoop: while(true){
                lint++;
                Node<K, V> thiz;
                synchronized (thizChild) {
                    if (thizChild.isOverRoot()) {
                        System.err.println("ROOT? this can not be!!! how can this be? " + lint);
                        return; // we are at root
                    }
                    if (
                            thizChild.parent instanceof Node<K, V> thizChildparent
                    ) {
                        thiz = thizChildparent;
                    }
                    else{
                        System.err.println("thizChild.parent instanceof Node<K, V> thizChildparent!!! how can this be? ");
                        continue nodeHierarchyLoop;
                    }
                }

                synchronized (thiz) {
                    thiz.blockedByRepair = true;
thiz.passLockedForInsertBarrier();
//thiz.enableLockForInsert();
                    if (thiz.left == thizChild) {
                        synchronized (thizChild) {
                            thizChild.blockedByRepair = true;
thizChild.passLockedForInsertBarrier();
//thizChild.enableLockForInsert();
                            if (thiz.right == null) {
                                int oldHeight = thiz.height;

                                int balanced = rebalanceSTATICnew3(
                                        thizChild,
                                        (child) -> {
                                            thiz.left = child;
                                            child.parent = thiz;
                                        }
                                );
                                if (balanced == OK_ROTATED) {
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    return; // OK_ROTATED;
                                }
                                thizChild.parent = thiz; // unblock for insert
                                thiz.height = thiz.left.height() + 1;
                                if (thiz.height <= oldHeight) {
                                    // System.err.println("how can this be? " + re);
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    //return; // OK_BALANCED_COMPENSATED_NULL
                                }
                                // BALANCED_BUT_HIGHER_NULL
                                if (thiz.isOverRoot()) {
                                    System.out.println("can not repair more n L");
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    return; // we are root. no need to balance with a sibling. no parent
                                }
                                thizChild.blockedByRepair = false;
                                thiz.blockedByRepair = false;
                                thizChild = thiz; // delegate to parent
                                continue nodeHierarchyLoop;
                            }
                                    synchronized (thiz.right) {
thiz.right.passLockedForInsertBarrier();
//thiz.right.enableLockForInsert();
                                        int oldHeightLR = thiz.height;
                                        int balanced = rebalanceSTATICnew3(
                                                thizChild,
                                                (child) -> {
                                                    thiz.left = child;
                                                    child.parent = thiz;
                                                }
                                        );
                                        if (balanced == OK_ROTATED) {
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            return; // OK_ROTATED;
                                        }
                                        thizChild.parent = thiz; // unblock for insert
                                        thiz.height = Math.max(thiz.left.height(), thiz.right.height()) + 1;
                                        if (thiz.height == oldHeightLR) {
                                            // System.err.println("how can this be? " + re);
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            //return; // OK_BALANCED_COMPENSATED
                                        }
                                        // BALANCED_BUT_HIGHER
                                        if (thiz.isOverRoot()) {
                                            System.err.println("can not repair more L");
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            return; // we are root. no need to balance with a sibling. no parent
                                        }
                                        thizChild.blockedByRepair = false;
                                        thiz.blockedByRepair = false;
                                        thizChild = thiz; // delegate to parent
                                        continue nodeHierarchyLoop;
                                    }
                            }
                    }
                    else if (thiz.right == thizChild) {
                        synchronized (thizChild) {
                            thizChild.blockedByRepair = true;
thizChild.passLockedForInsertBarrier();
//thizChild.enableLockForInsert();
                            if (thiz.left == null) {
                                int oldHeight = thiz.height;
                                int balanced = rebalanceSTATICnew3(
                                        thizChild,
                                        (child) -> {
                                            thiz.right = child;
                                            child.parent = thiz;
                                        }
                                );
                                if (balanced == OK_ROTATED) {
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    return;// OK_ROTATED;
                                }
                                thiz.height = thiz.right.height() + 1;
                                if (thiz.height <= oldHeight) {
                                    // System.err.println("how can this be? " + re);
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    //return; // OK_BALANCED_COMPENSATED_NULL
                                }
                                // BALANCED_BUT_HIGHER_NULL
                                if (thiz.isOverRoot()) {
                                    //System.out.println("can not repair more n R");
                                    thizChild.blockedByRepair = false;
                                    thiz.blockedByRepair = false;
                                    return; // we are root. no need to balance with a sibling. no parent
                                }
                                thizChild.blockedByRepair = false;
                                thiz.blockedByRepair = false;
                                thizChild = thiz; // delegate to parent
                                continue nodeHierarchyLoop;
                            }
                                    synchronized (thiz.left) {
thiz.left.passLockedForInsertBarrier();
//thiz.left.enableLockForInsert();
                                        int oldHeightLR = thiz.height;
                                        int balanced = rebalanceSTATICnew3(
                                                thizChild,
                                                (child) -> {
                                                    thiz.right = child;
                                                    child.parent = thiz;
                                                }
                                        );
                                        if (balanced == OK_ROTATED) {
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            return; // OK_ROTATED
                                        }
                                        thiz.height = Math.max(thiz.left.height(), thiz.right.height()) + 1;
                                        if (thiz.height == oldHeightLR) {
                                            // System.err.println("how can this be? " + re);
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            //return; // OK_BALANCED_COMPENSATED
                                        }
                                        // BALANCED_BUT_HIGHER
                                        if (thiz.isOverRoot()) {
                                            //System.out.println("can not repair more R");
                                            thizChild.blockedByRepair = false;
                                            thiz.blockedByRepair = false;
                                            return; // we are root. no need to balance with a sibling. no parent
                                        }
                                        thizChild.blockedByRepair = false;
                                        thiz.blockedByRepair = false;
                                        thizChild = thiz; // delegate to parent
                                        continue nodeHierarchyLoop;
                                    }
                        }
                    }
                    // retry
                    thiz.blockedByRepair = false;
                    //System.err.println("was this changed?");
                }
            }

        }

        private static <K extends Comparable<K>, V> void repairWithWriteLocks(Node<K, V> start) {
            Node<K, V> current = (Node<K, V>) start;
            start = null;
            int guard = 0;
            int mode = MODE_BALANCE;
            while (current != null && !current.isOverRoot()) {
                if (++guard > 1_000_000) {
                    throw new IllegalStateException("AVL repair did not converge for key " + current.key);
                }

                Node<K, V> parent = (Node<K, V>) current.parent;
                int parentHeightOld = parent.height;
                // LOGGING: parentHeightOld wird OHNE lock gelesen!
                // boolean heightChangedByOtherThread = false;

                Node<K, V> l = current.left;
                Node<K, V> r = current.right;
                Node<K, V> whatever = rebalanceOneLevelWithWriteLocks(current, mode, start);
                if(whatever == null){
                    if(mode == MODE_BALANCE){
                        //rebalanceOneLevelWithWriteLocks(l, mode, start);
                        //rebalanceOneLevelWithWriteLocks(r, mode, start);
                        mode = MODE_HEIGHT;
                        current = (Node<K, V>) current.parent;
                    }
                    else{
                        current = null;
                    }
                }
                else{
                    current = whatever;
                }

      /*
                if(whatever == null){
                    // we rotated
                    if(current.parent == parent){
                        if(parentHeightOld == parent.height){
                            //System.out.println(current.key + "! rotated, but parent was not changed. did another thread rotate? however height not changed, so we are done");
                            current = null;
                        }
                        else{
                            //System.out.println(current.key + "! rotated, but parent was not changed. did another thread rotate? however height was changed, so i know WE are not done. but I am done, it is not my job to rotate twice");
                            current = null;
                        }
                    }
                    else{
                        //System.out.println("rotated, so we are done");
                        current = null;
                    }
                    start = null;
                }
                else{
                    // we are not rotated.
                    start = null;
                    current = whatever;
      */
/*
                    if(current.parent == whatever){
                        if(current.parent == parent){
                            if(parentHeightOld == parent.height){

                                if(current == parent.right){// parent merges left and right. but continuing to repair only half of the cases upwards doesn't work
                                    //System.out.println("not rotated, height not changed, so we are done, but for whatever reason we go out of balance stopping here, so i keep going");
                                    start = current;
                                    current = (Node<K, V>) current.parent;
                                }
                                else{
                                    //System.out.println("not rotated, height not changed, so we are done, but for whatever reason we go out of balance stopping here, so i keep going");
                                    start = current;
                                    current = (Node<K, V>) current.parent;
                                }

                            }
                            else{
                                //System.out.println("not rotated, height has changed, so we are not done");
                                start = current;
                                current = (Node<K, V>) current.parent;
                            }
                        }
                        else{
                            //System.out.println("not rotated, but parent changed. did other thread rotate? it will not care about parent, so i take over...");
                            start = current;
                            current = (Node<K, V>) current.parent;
                        }
                    }
                    else{
                        if(current.parent == parent){
                            if(parentHeightOld == parent.height){
                                //System.out.println("never happens: not rotated, but returnedCurrent is not parent of current. what happend?");

                            }
                            else{
                                //System.out.println(current.key + " super super rarely: not rotated, but returnedCurrent is not parent of current. what happend? height has changed, so we are not done");
                                start = current;
                                current = (Node<K, V>) current.parent;
                            }
                        }
                        else{
                            //System.out.println(current.key + " super rarely: not rotated, but returnedCurrent is not parent of current and but parent changed. what happend? did other thread rotate? it will not care about parent, so i take over...");
                            start = current;
                            current = (Node<K, V>) current.parent;// it does not help to repeat current repair
                        }
                    }
*/

//                }
            }
        }

        private static <K extends Comparable<K>, V> Node<K, V> rebalanceOneLevelWithWriteLocks(Node<K, V> current, int mode, Node grandchild) {
            if (current == null) {
                return null;
            }
            if (current.isOverRoot()) {
                return null;
            }

            int retryCount = 0;
            while (true) {
                if (!(current.parent instanceof Node<?, ?> parentUntyped)) {
                    System.err.println("this does not happen");
                    return null;
                }
                @SuppressWarnings("unchecked")
                Node<K, V> parent = (Node<K, V>) parentUntyped;

                parent.lockWrite();
                int oldHeight = parent.height;
                boolean parentLocked = true;
                try {
                    if (current.parent != parent || !isDirectChild(parent, current)) {
                        //retryBackoff(++retryCount);
                        // i am on the wrong path. go to the right one
                        //System.err.println("my parent has changed " + current.key);
                        continue;
                    }
                    /*if (!current.tryLockWrite()) {
                        retryBackoff(++retryCount);
                        continue;
                    }*/
                    current.lockWrite();
                    boolean currentLocked = true;
                    try {
                        if(grandchild != null && grandchild.parent != current){
                            Node<K, V> grandchildParent = (Node<K, V>) grandchild.parent;
                            current.unlockWrite();
                            currentLocked = false;
                            parent.unlockWrite();
                            parentLocked = false;
                            return rebalanceOneLevelWithWriteLocks(grandchildParent, mode, grandchild);
                        }
                        if (current.parent != parent || !isDirectChild(parent, current)) {
                            System.err.println("this can not happen since parent is locked - but looks like it can");
                            continue;
                        }

                        //LocalRebalanceStatus rebalanceStatus = rebalanceAtLocked(parent, current);

                        return rebalanceAtLocked(parent, current, mode,"i");

                        /* SCHWACHSINN // LOGGING: Check if parent.height changed since we locked parent
                        if (rebalanceStatus == LocalRebalanceStatus.BALANCED_HEIGHT_NOT_CHANGED
                            || rebalanceStatus == LocalRebalanceStatus.BALANCED) {
                            if (oldHeight != parent.height) {
                                System.err.println("[RACE DETECTED] key=" + current.key 
                                    + " oldHeight=" + oldHeight 
                                    + " currentParentHeight=" + parent.height
                                    + " status=" + rebalanceStatus
                                    + " (parent.height changed while current was locked)");
                            }
                        } */

/*
                        if (rebalanceStatus == LocalRebalanceStatus.ROTATED) {
                            //return parent.isOverRoot() ? null : parent;
                            return null;
                        }

                        if (
//                                   parent.height > 4 &&
//                                   oldHeight == parent.height &&
                                  rebalanceStatus == LocalRebalanceStatus.BALANCED_HEIGHT_NOT_CHANGED
                        ) {
                            return null;
                        }

                        parent.recalculateHeightLocked();
*/


/*
                        if (oldHeight == parent.height) {
                            if (rebalanceStatus == LocalRebalanceStatus.BALANCED_HEIGHT_NOT_CHANGED) {
                                int balanc = heightOf(((Node<K, V>) current.parent).left) - heightOf(((Node<K, V>) current.parent).right);
                                if(current.height > 2
                                //        && -2 < balanc && balanc < 2
                                ){//if( -2 < balanc && balanc < 2 ){
                                    return null;//(Node<K, V>) current.parent;//(Node<K, V>) current.parent;
                                }
                                //return parent.isOverRoot() ? null : parent;
                                return (Node<K, V>) current.parent; //current == parent.right ? null : (Node<K, V>) current.parent;
                            }
                            return (Node<K, V>) current.parent;
                        }
                        else if (rebalanceStatus == LocalRebalanceStatus.BALANCED_HEIGHT_NOT_CHANGED) {
                            return (Node<K, V>) current.parent;
                        }
*/

//                        return (Node<K, V>) current.parent;
                    }
                    finally {
                        if(currentLocked) {
                            current.unlockWrite();
                        }
                    }
                }
                finally {
                    if(parentLocked) {
                        parent.unlockWrite();
                    }
                }
            }
        }


        private static <K extends Comparable<K>, V> boolean isDirectChild(Node<K, V> parent, Node<K, V> child) {
            if (! parent.isLockWrite()) {
                System.err.println("not locked");
            }
            return parent.left == child || parent.right == child;
        }

        private static <K extends Comparable<K>, V> void replaceChildLocked(Node<K, V> parent, Node<K, V> oldChild, Node<K, V> newChild) {
            if (! parent.isLockWrite()) {
                System.err.println("not locked");
            }
            if (parent.left == oldChild) {
                parent.left = newChild;
            }
            else if (parent.right == oldChild) {
                parent.right = newChild;
            }
            else {
                throw new IllegalStateException("AVL rotation parent/child link changed while locked");
            }
            if (! newChild.isLockWrite()) {
                System.err.println("not locked");
            }
            newChild.parent = parent;
        }

        static int MODE_HEIGHT = 0;
        static int MODE_BALANCE = 1;
        private static <K extends Comparable<K>, V> Node<K, V> rebalanceAtLocked(Node<K, V> parent, Node<K, V> current, int mode, String info) {
            while (true) {

                boolean currentWasLeft = false;
                Node<K, V> parentright = parent.right;
                Node<K, V> parentleft = parent.left;
                if (current == parent.left) {
                    currentWasLeft = true;
                }
                else if (current == parent.right) {
                    currentWasLeft = false;
                }
                else {
                    System.err.println("this can not be, because current+parent is locked");
                }

                Node<K, V> left = current.left;
                Node<K, V> right = current.right;
                boolean leftLocked = false;
                boolean rightLocked = false;

                if (left == null && right == null) {
                    return parent;
                }

                if (left != null) {
                    left.lockWrite();
                    leftLocked = true;
                }
                if (right != null) {
                    right.lockWrite();
                    rightLocked = true;
                }

                // After acquiring locks, check if current's references changed
                if (current.left != left || current.right != right) {
                    // Path changed - unlock what we locked and retry
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                    System.err.println("this can not be, because current is locked");
                    continue;
                }

                int leftheight = heightOf(left);
                int rightheight = heightOf(right);

                try {

                    int oldHeight = current.height;
                    int oldParentHeight = parent.height;
                    current.recalculateHeightLocked();
                    if(current.height < 2){
                        System.err.println("left == null && right == null");
                        //return parent;
                    }

                    if(mode == MODE_BALANCE) {
                        int balance = heightOf(left) - heightOf(right);
                        if (heightOf(left) > 1 && left != null && balance > 1) {
                            if (info.length() > 1) {
                                System.out.println("rebalanceLeftHeavyLocked L " + info);
                            }
                            //if (balance > 1 && right != null) {
                            LocalRebalanceStatus re = rebalanceLeftHeavyLocked(parent, current, left);
                            //current.recalculateHeightLocked();// überflüssig?
                            if (((Node<K, V>) current.parent).height < current.height + 1) {
                                //return (Node<K, V>)current.parent;
                            }
                            if (currentWasLeft) {
                                if (current == parent.left) {
                                    System.err.println("Hey did we not rotate? this can not be");
                                }
                                if (parent.height == parent.left.height + 1) {
                                    //return null;
                                }
                                if (parent.height > parent.left.height + 1) {
                                    //return null;
                                }
                            } else {
                                if (current == parent.right) {
                                    System.err.println("Hey did we not rotate? this can not be");
                                }
                                if (parent.height == parent.right.height + 1) {
                                    //return null;
                                }
                                if (parent.height > parent.right.height + 1) {
                                    //return null;
                                }
                            }
                            //OMG left.validateNode(null,null,false);
                            //System.err.println("this can not be, because we rotated");
                            //rebalanceAtLocked((Node<K, V>)current.parent, current, mode, info);// warum wirkt das so gut?
                            //if(left != null){
                            //    rebalanceAtLocked((Node<K, V>)left.parent, left, mode, info);
                            //}

                            int newLeftHeight = Math.max(heightOf(left.left), heightOf(left.right)) + 1;
                            if(newLeftHeight == leftheight){
                                int newParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                                if(newParentHeight == oldParentHeight){
                                    return null;
                                }
                                else{
                                    return current;//(Node<K, V>)current.parent;//parent;//
                                }
                            }
                            else{
                                return current;
                            }
                            //return current;//(Node<K, V>)current.parent;//parent;//null;//
                        }
                        if (heightOf(right) > 1 && right != null && balance < -1) {
                            if (info.length() > 1) {
                                System.out.println("rebalanceLeftHeavyLocked R " + info);
                            }
                            //if (balance < -1 && left != null) {
                            LocalRebalanceStatus re = rebalanceRightHeavyLocked(parent, current, right);
                            //current.recalculateHeightLocked();// überflüssig?
                            if (((Node<K, V>) current.parent).height < current.height + 1) {
                                //return (Node<K, V>)current.parent;
                            }
                            if (currentWasLeft) {
                                if (current == parent.left) {
                                    System.err.println("Hey did we not rotate? this can not be");
                                }
                                if (parent.height == parent.left.height + 1) {
                                    //return null;
                                }
                                if (parent.height > parent.left.height + 1) {
                                    //return null;
                                }
                            } else {
                                if (current == parent.right) {
                                    System.err.println("Hey did we not rotate? this can not be");
                                }
                                if (parent.height == parent.right.height + 1) {
                                    //return null;
                                }
                                if (parent.height > parent.right.height + 1) {
                                    //return null;
                                }
                            }
                            //OMG right.validateNode(null,null,false);
                            //System.err.println("this can not be, because we rotated");
                            //rebalanceAtLocked((Node<K, V>)current.parent, current, mode, info);// warum wirkt das so gut?
                            //if(right != null) {
                            //    rebalanceAtLocked((Node<K, V>) right.parent, right, mode, info);
                            //}
                            int newRightHeight = Math.max(heightOf(right.left), heightOf(right.right)) + 1;
                            if(newRightHeight == rightheight){
                                int newParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                                if(newParentHeight == oldParentHeight){
                                    return null;
                                }
                                else {
                                    return current;//(Node<K, V>)current.parent;//parent;//
                                }
                            }
                            else {
                                return current;
                            }
                            //return current;//(Node<K, V>)current.parent;//parent;//null;//
                        }
                        return parent;//(Node<K, V>)current.parent;//parent;
                    }

                    if(oldHeight == current.height){
                        return null;
                    }
                    return parent;//(Node<K, V>)current.parent;//

/*
                    if(oldHeight == current.height){
//                        System.err.println("how can height be unchanged?");
                        if(((Node<K, V>)current.parent).height == current.height + 1){
                            //return null;// wenn wir das tun, wird ggf. nicht balanciert weiter oben
                        }
                    }

                    if(parent != current.parent){
                        //rebalanceAtLocked((Node<K, V>)current.parent, current, info + " " + current.parent.key);// warum wirkt das so gut?
                        return parent;//(Node<K, V>)current.parent;//
                    }

                    int newParentHeight = Math.max(heightOf(parent.left), heightOf(parent.right)) + 1;
                    if(oldHeight == current.height){
                        if(oldParentHeight == newParentHeight){
                            //parent.validateNode(null,null,false);
                            return null;
                        }
                        else{
                            return parent;//(Node<K, V>)current.parent;//
                        }
                    }
                    else{
                        return (Node<K, V>)current.parent;//parent;//
                    }
*/

/*
                    if(((Node<K, V>)current.parent).height < current.height + 1){
                        return (Node<K, V>)current.parent;
                    }
                    if(currentWasLeft){
                        if(current != parent.left){
                            //System.err.println("Hey did we rotate? this can not be");
                        }
                        if(parent.height == parent.left.height + 1){
                            //return null;
                        }
                        if(parent.height > parent.left.height + 1){
                            //return null;
                        }
                    }
                    else{
                        if(current != parent.right){
                            //System.err.println("Hey did we rotate? this can not be");
                        }
                        if(parent.height == parent.right.height + 1){
                            //return null;
                        }
                        if(parent.height > parent.right.height + 1){
                            //return null;
                        }
                    }
                    return (Node<K, V>)current.parent;//parent;//
*/
                }
                finally {
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> LocalRebalanceStatus rebalanceAtLockedOrg(Node<K, V> parent, Node<K, V> current) {
            while (true) {

                boolean currentWasLeft = false;
                Node<K, V> parentright = parent.right;
                Node<K, V> parentleft = parent.left;
                if (current == parent.left) {
                    currentWasLeft = true;
                }
                else if (current == parent.right) {
                    currentWasLeft = false;
                }
                else {
                    System.err.println("this can not be, because current+parent is locked");
                }

                Node<K, V> left = current.left;
                Node<K, V> right = current.right;
                boolean leftLocked = false;
                boolean rightLocked = false;
                if (left != null) {
                    left.lockWrite();
                    leftLocked = true;
                }
                if (right != null) {
                    right.lockWrite();
                    rightLocked = true;
                }

                // After acquiring locks, check if current's references changed
                if (current.left != left || current.right != right) {
                    // Path changed - unlock what we locked and retry
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                    System.err.println("this can not be, because current is locked");
                    continue;
                }

                int leftheight = heightOf(left);
                int rightheight = heightOf(right);

                try {
                    int oldHeight = current.height;
                    int balance = heightOf(left) - heightOf(right);
                    if (current.height > 2 && balance > 1 && left != null) {
                    //if (balance > 1 && right != null) {
                        LocalRebalanceStatus re = rebalanceLeftHeavyLocked(parent, current, left);
                        if(currentWasLeft){
                            if(current == parent.left){
                                System.err.println("Hey did we not rotate? this can not be");
                            }
                            if(parent.height == parent.left.height + 1){
                                return re;
                            }
                        }
                        else{
                            if(current == parent.right){
                                System.err.println("Hey did we not rotate? this can not be");
                            }
                            if(parent.height == parent.right.height + 1){
                                return re;
                            }
                        }
                        //OMG left.validateNode(null,null,false);
                        //System.err.println("this can not be, because we rotated");
                        //return re;
                        if(currentWasLeft &&
                                ((Node<K, V>)current.parent).height >= parent.left.height + 1){
                            return re;
                        }
                        if(!currentWasLeft &&
                                ((Node<K, V>)current.parent).height >= parent.right.height + 1){
                            return re;
                        }
                        System.err.println("this can not be, because we rotated");
                    }
                    if (current.height > 2 && balance < -1 && right != null) {
                    //if (balance < -1 && left != null) {
                        LocalRebalanceStatus re =  rebalanceRightHeavyLocked(parent, current, right);
                        if(currentWasLeft){
                            if(current == parent.left){
                                System.err.println("Hey did we not rotate? this can not be");
                            }
                            if(parent.height == parent.left.height + 1){
                                //return re;
                            }
                        }
                        else{
                            if(current == parent.right){
                                System.err.println("Hey did we not rotate? this can not be");
                            }
                            if(parent.height == parent.right.height + 1){
                                //return re;
                            }
                        }
                        //OMG right.validateNode(null,null,false);
                        //System.err.println("this can not be, because we rotated");
                        //return re;
                        if(currentWasLeft &&
                                ((Node<K, V>)current.parent).height >= parent.left.height + 1){
                            return re;
                        }
                        if(!currentWasLeft &&
                                ((Node<K, V>)current.parent).height >= parent.right.height + 1){
                            return re;
                        }
                        System.err.println("this can not be, because we rotated");
                    }
                    current.recalculateHeightLocked();
                    if(current.height > 2 &&
                            oldHeight == current.height){
                        if(
                                (
                                        currentWasLeft &&
                                                parent.height == parent.left.height + 1
                                )
                                        ||
                                (
                                        !currentWasLeft &&
                                                parent.height == parent.right.height + 1
                                )
                        ){
                            return LocalRebalanceStatus.BALANCED_HEIGHT_NOT_CHANGED;
                        }
                        else{
                            return LocalRebalanceStatus.BALANCED;
                        }
                    }

                    return LocalRebalanceStatus.BALANCED;
                }
                finally {
                    if (rightLocked) {
                        right.unlockWrite();
                    }
                    if (leftLocked) {
                        left.unlockWrite();
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> LocalRebalanceStatus rebalanceLeftHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {
            while (true) {
                Node<K, V> leftLeft = left.left;
                Node<K, V> leftRight = left.right;
                boolean leftLeftLocked = false;
                boolean leftRightLocked = false;
                if (leftLeft != null) {
                    leftLeft.lockWrite();
                    leftLeftLocked = true;
                }
                if (leftRight != null) {
                    leftRight.lockWrite();
                    leftRightLocked = true;
                }
                
                // Check if left's children changed during locking
                if (left.left != leftLeft || left.right != leftRight) {
                    // Unlock and retry
                    if (leftRightLocked) {
                        leftRight.unlockWrite();
                    }
                    if (leftLeftLocked) {
                        leftLeft.unlockWrite();
                    }
                    System.err.println("this can not be, because left is locked");
                    continue;
                }
                
                try {
                if (heightOf(leftRight) > heightOf(leftLeft) && leftRight == null) {
System.err.println("this never should be");
                }
                if (heightOf(leftRight) > heightOf(leftLeft) && leftRight != null) {

                    while (true) {
                        Node<K, V> innerLeft = leftRight.left;
                        Node<K, V> innerRight = leftRight.right;
                        boolean innerLeftLocked = false;
                        boolean innerRightLocked = false;
                        if (innerLeft != null) {
                            innerLeft.lockWrite();
                            innerLeftLocked = true;
                        }
                        if (innerRight != null) {
                            innerRight.lockWrite();
                            innerRightLocked = true;
                        }
                        
                        // Check if leftRight's children changed during locking
                        if (leftRight.left != innerLeft || leftRight.right != innerRight) {
                            // Unlock and retry
                            if (innerRightLocked) {
                                innerRight.unlockWrite();
                            }
                            if (innerLeftLocked) {
                                innerLeft.unlockWrite();
                            }
                            System.err.println("this can not be, because leftRight is locked");
                            continue;
                        }
                        
                        try {
                            rotateLeftRightLocked(parent, current, left, leftRight);
                            return LocalRebalanceStatus.ROTATED;
                        }
                        finally {
                            if (innerRightLocked) {
                                innerRight.unlockWrite();
                            }
                            if (innerLeftLocked) {
                                innerLeft.unlockWrite();
                            }
                        }
                    }
                }
                rotateRightLocked(parent, current, left);
                return LocalRebalanceStatus.ROTATED;
                }
                finally {
                    if (leftRightLocked) {
                        leftRight.unlockWrite();
                    }
                    if (leftLeftLocked) {
                        leftLeft.unlockWrite();
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> LocalRebalanceStatus rebalanceRightHeavyLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            while (true) {
                Node<K, V> rightLeft = right.left;
                Node<K, V> rightRight = right.right;
                boolean rightLeftLocked = false;
                boolean rightRightLocked = false;
                if (rightLeft != null) {
                    rightLeft.lockWrite();
                    rightLeftLocked = true;
                }
                if (rightRight != null) {
                    rightRight.lockWrite();
                    rightRightLocked = true;
                }
                
                // Check if right's children changed during locking
                if (right.left != rightLeft || right.right != rightRight) {
                    // Unlock and retry
                    if (rightRightLocked) {
                        rightRight.unlockWrite();
                    }
                    if (rightLeftLocked) {
                        rightLeft.unlockWrite();
                    }
                    System.err.println("this can not be, because right is locked");
                    continue;
                }
                
                try {
                if (heightOf(rightLeft) > heightOf(rightRight) && rightLeft == null) {
                    System.err.println("this never should be");
                }
                if (heightOf(rightLeft) > heightOf(rightRight) && rightLeft != null) {
                    while (true) {
                        Node<K, V> innerLeft = rightLeft.left;
                        Node<K, V> innerRight = rightLeft.right;
                        boolean innerLeftLocked = false;
                        boolean innerRightLocked = false;
                        if (innerLeft != null) {
                            innerLeft.lockWrite();
                            innerLeftLocked = true;
                        }
                        if (innerRight != null) {
                            innerRight.lockWrite();
                            innerRightLocked = true;
                        }
                        
                        // Check if rightLeft's children changed during locking
                        if (rightLeft.left != innerLeft || rightLeft.right != innerRight) {
                            // Unlock and retry
                            if (innerRightLocked) {
                                innerRight.unlockWrite();
                            }
                            if (innerLeftLocked) {
                                innerLeft.unlockWrite();
                            }
                            System.err.println("this can not be, because rightLeft is locked");
                            continue;
                        }
                        
                        try {
                            rotateRightLeftLocked(parent, current, right, rightLeft);
                            return LocalRebalanceStatus.ROTATED;
                        }
                        finally {
                            if (innerRightLocked) {
                                innerRight.unlockWrite();
                            }
                            if (innerLeftLocked) {
                                innerLeft.unlockWrite();
                            }
                        }
                    }
                }
                rotateLeftLocked(parent, current, right);
                return LocalRebalanceStatus.ROTATED;
                }
                finally {
                    if (rightRightLocked) {
                        rightRight.unlockWrite();
                    }
                    if (rightLeftLocked) {
                        rightLeft.unlockWrite();
                    }
                }
            }
        }

        private static <K extends Comparable<K>, V> Node<K, V> rotateLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right) {
            if (! right.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> rightLeft = right.left;
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.right = rightLeft;
            if (rightLeft != null) {
                if (! rightLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                rightLeft.parent = current;
            }
            right.left = current;
            current.parent = right;
            replaceChildLocked(parent, current, right);
            current.recalculateHeightLocked();
            right.recalculateHeightLocked();
            return right;
        }

        private static <K extends Comparable<K>, V> Node<K, V> rotateRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left) {
            if (! left.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> leftRight = left.right;
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.left = leftRight;
            if (leftRight != null) {
                if (! leftRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                leftRight.parent = current;
            }
            left.right = current;
            current.parent = left;
            replaceChildLocked(parent, current, left);
            current.recalculateHeightLocked();
            left.recalculateHeightLocked();
            return left;
        }

        private static <K extends Comparable<K>, V> Node<K, V> rotateLeftRightLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> left, Node<K, V> leftRight) {
            if (! leftRight.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = leftRight.left;
            Node<K, V> middleRight = leftRight.right;

            if (! left.isLockWrite()) {
                System.err.println("not locked");
            }
            left.right = middleLeft;
            if (middleLeft != null) {
                if (! middleLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = left;
            }
            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.left = middleRight;
            if (middleRight != null) {
                if (! middleRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleRight.parent = current;
            }


            leftRight.left = left;
            left.parent = leftRight;
            leftRight.right = current;
            current.parent = leftRight;
            replaceChildLocked(parent, current, leftRight);

            left.recalculateHeightLocked();
            current.recalculateHeightLocked();
            leftRight.recalculateHeightLocked();
            return leftRight;
        }

        private static <K extends Comparable<K>, V> Node<K, V> rotateRightLeftLocked(Node<K, V> parent, Node<K, V> current, Node<K, V> right, Node<K, V> rightLeft) {
            if (! rightLeft.isLockWrite()) {
                System.err.println("not locked");
            }
            Node<K, V> middleLeft = rightLeft.left;
            Node<K, V> middleRight = rightLeft.right;

            if (! current.isLockWrite()) {
                System.err.println("not locked");
            }
            current.right = middleLeft;
            if (middleLeft != null) {
                if (! middleLeft.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleLeft.parent = current;
            }
            if (! right.isLockWrite()) {
                System.err.println("not locked");
            }
            right.left = middleRight;
            if (middleRight != null) {
                if (! middleRight.isLockWrite()) {
                    System.err.println("not locked");
                }
                middleRight.parent = right;
            }

            rightLeft.left = current;
            current.parent = rightLeft;
            rightLeft.right = right;
            right.parent = rightLeft;
            replaceChildLocked(parent, current, rightLeft);

            current.recalculateHeightLocked();
            right.recalculateHeightLocked();
            rightLeft.recalculateHeightLocked();
            return rightLeft;
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return keyToInsert.compareTo(this.key);
        }
        
        /// /////////////////////////////////////////////////

        @Override
        public boolean isOverRoot() {
            return this.parent == this;
        }



        protected boolean isLockedForInsert() {
            return this.blockedByInsert.get() > 0;
        }



        private final AtomicInteger blockedByBalance = new AtomicInteger(0);






        public int deleteRecursiveNEW(Assigment<K, V> unblockParent, K keyToDelete) {
            return 1;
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
                    oldLeft = this.left;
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
                    oldRight = this.right;
                }
                if (oldRight == null) {
                    return null;// todo this.left might is a blocker
                } else {
                    return oldRight.find(keyToFind);
                }
            }
            return this;
        }

        static <K extends Comparable<K>, V> int rebalanceSTATICnew3(Node<K, V> synchronizedThiz, Assigment<K, V> assigment) {
            int thisBalance;

            if (synchronizedThiz.left == null) {
                if (synchronizedThiz.right == null) {
                    synchronizedThiz.height = 1;
                    return BALANCED;
                }
                synchronized (synchronizedThiz.right) {
                    Node<K, V> synchronizedThizright = synchronizedThiz.right;
                    synchronizedThizright.blockedByRepair = true;
synchronizedThiz.right.passLockedForInsertBarrier();
//synchronizedThiz.right.enableLockForInsert();
                    thisBalance = -synchronizedThiz.right.height;
                    if (thisBalance < -1) {
                        rebalanceSTATICnewRightHeavy(synchronizedThiz, assigment, synchronizedThiz.right);
                        synchronizedThizright.blockedByRepair = false;
                        return OK_ROTATED;
                    }
                    synchronizedThiz.height = synchronizedThiz.right.height + 1;
                    synchronizedThizright.blockedByRepair = false;
                    return BALANCED;
                }
            } else if (synchronizedThiz.right == null) {
                synchronized (synchronizedThiz.left) {
                    Node<K, V> synchronizedThizleft = synchronizedThiz.left;
                    synchronizedThizleft.blockedByRepair = true;
synchronizedThiz.left.passLockedForInsertBarrier();
//synchronizedThiz.left.enableLockForInsert();
                    thisBalance = synchronizedThiz.left.height;
                    if (thisBalance > 1) {
                        rebalanceSTATICnewLeftHeavy(synchronizedThiz, assigment, synchronizedThiz.left);
                        synchronizedThizleft.blockedByRepair = false;
                        return OK_ROTATED;
                    }
                    synchronizedThiz.height = synchronizedThiz.left.height + 1;
                    synchronizedThizleft.blockedByRepair = false;
                    return BALANCED;
                }
            } else {
                synchronized (synchronizedThiz.left) {
                    Node<K, V> synchronizedThizleft = synchronizedThiz.left;
                    synchronizedThizleft.blockedByRepair = true;
synchronizedThiz.left.passLockedForInsertBarrier();
//synchronizedThiz.left.enableLockForInsert();
                    synchronized (synchronizedThiz.right) {
                        Node<K, V> synchronizedThizright = synchronizedThiz.right;
                        synchronizedThizright.blockedByRepair = true;
synchronizedThiz.right.passLockedForInsertBarrier();
//synchronizedThiz.right.enableLockForInsert();
                        thisBalance = synchronizedThiz.left.height - synchronizedThiz.right.height;
                        if (thisBalance > 1) {
                            rebalanceSTATICnewLeftHeavy(synchronizedThiz, assigment, synchronizedThiz.left);
                            synchronizedThizleft.blockedByRepair = false;
                            synchronizedThizright.blockedByRepair = false;
                            return OK_ROTATED;
                        } else if (thisBalance < -1) {
                            rebalanceSTATICnewRightHeavy(synchronizedThiz, assigment, synchronizedThiz.right);
                            synchronizedThizleft.blockedByRepair = false;
                            synchronizedThizright.blockedByRepair = false;
                            return OK_ROTATED;
                        }
                        synchronizedThiz.height = Math.max(synchronizedThiz.left.height, synchronizedThiz.right.height) + 1;
                        synchronizedThizleft.blockedByRepair = false;
                        synchronizedThizright.blockedByRepair = false;
                        return BALANCED;
                    }
                }
            }

        }

        private static <K extends Comparable<K>, V> void rebalanceSTATICnewRightHeavy(Node<K, V> synchronizedThiz, Assigment<K, V> assigment, Node<K, V> synchronizedThizright) {
            if (synchronizedThizright.left == null) {
                // right heavy
                rotateLeftNEW(synchronizedThiz);
                assigment.assign(synchronizedThizright);
            }
            else {
                synchronized (synchronizedThizright.left) {
                    Node synchronizedThizrightleft = synchronizedThizright.left;
                    synchronizedThizrightleft.blockedByRepair = true;
synchronizedThizright.left.passLockedForInsertBarrier();
//synchronizedThizright.left.enableLockForInsert();
//if(synchronizedThizright.left.isLockedForInsert()){System.err.println("upps");}
                    if (synchronizedThizright.right == null) {
                        // right left heavy
                        rotateRightLeftNEW(synchronizedThiz, synchronizedThizright, synchronizedThizright.left);
                        assigment.assign(synchronizedThizrightleft);
                    }
                    else {
                        synchronized (synchronizedThizright.right) { // we need this to read synchronizedThizright.right.height
                            Node synchronizedThizrightright = synchronizedThizright.right;
                            synchronizedThizrightright.blockedByRepair = true;
synchronizedThizright.right.passLockedForInsertBarrier();
//synchronizedThizright.right.enableLockForInsert();
//if(synchronizedThizright.right.isLockedForInsert()){System.err.println("upps");}
                            if (synchronizedThizright.left.height - synchronizedThizright.right.height > 0) {
                                // right left heavy
                                rotateRightLeftNEW(synchronizedThiz, synchronizedThizright, synchronizedThizright.left);
                                assigment.assign(synchronizedThizrightleft);
                            }
                            else {
                                // right heavy
                                rotateLeftNEW(synchronizedThiz);
                                assigment.assign(synchronizedThizright);
                            }
                            synchronizedThizrightright.blockedByRepair = false;
                        }
                    }
                    synchronizedThizrightleft.blockedByRepair = false;
                }
            }
        }

        private static <K extends Comparable<K>, V> void rotateRightLeftNEW(Node<K, V> synchronizedThiz, Node<K, V> synchronizedThizright, Node<K, V> synchronizedThisrightleft) {
            // rotate rightLeft
            rotateRightNEW(synchronizedThizright);
            synchronizedThiz.right = synchronizedThisrightleft;
            synchronizedThisrightleft.parent = synchronizedThiz;
            rotateLeftNEW(synchronizedThiz);

        }

        private static <K extends Comparable<K>, V> void rebalanceSTATICnewLeftHeavy(Node<K, V> synchronizedThiz, Assigment<K, V> assigment, Node<K, V> synchronizedThizleft) {
            if (synchronizedThizleft.right == null) {
                // left heavy
                rotateRightNEW(synchronizedThiz);
                assigment.assign(synchronizedThizleft);
            }
            else {
                synchronized (synchronizedThizleft.right) {
                    Node synchronizedThizleftright = synchronizedThizleft.right;
                    synchronizedThizleftright.blockedByRepair = true;
synchronizedThizleft.right.passLockedForInsertBarrier();
//synchronizedThizleft.right.enableLockForInsert();
//if(synchronizedThizleft.right.isLockedForInsert()){System.err.println("upps");}
                    if (synchronizedThizleft.left == null) {
                        // left right heavy
                        //Node<K, V> synchronizedThizleftright = synchronizedThizleft.right;
                        rotateLeftRightNEW(synchronizedThiz, synchronizedThizleft, synchronizedThizleft.right);
                        assigment.assign(synchronizedThizleftright);
                    }
                    else {
                        synchronized (synchronizedThizleft.left) { // we need this to read synchronizedThizleft.left.height
                            Node<K, V> synchronizedThizleftleft = synchronizedThizleft.left;
                            synchronizedThizleftleft.blockedByRepair = true;
synchronizedThizleft.left.passLockedForInsertBarrier();
//synchronizedThizleft.left.enableLockForInsert();
//if(synchronizedThizleft.left.isLockedForInsert()){System.err.println("upps");}
                            if (synchronizedThizleft.left.height - synchronizedThizleft.right.height < 0) { // thiz.left.balanceNEW() < 0
                                // left right heavy
                                rotateLeftRightNEW(synchronizedThiz, synchronizedThizleft, synchronizedThizleft.right);
                                assigment.assign(synchronizedThizleftright);
                            } else {
                                // left heavy
                                rotateRightNEW(synchronizedThiz);
                                assigment.assign(synchronizedThizleft);
                            }
                            synchronizedThizleftleft.blockedByRepair = false;
                        }
                    }
                    synchronizedThizleftright.blockedByRepair = false;
                }
            }
        }

        private static <K extends Comparable<K>, V> void rotateLeftRightNEW(Node<K, V> synchronizedThiz, Node<K, V> synchronizedThizleft, Node<K, V> synchronizedThizleftright) {
            // rotate leftRight
            rotateLeftNEW(synchronizedThizleft);
            synchronizedThiz.left = synchronizedThizleftright;
            synchronizedThizleftright.parent = synchronizedThiz;
            rotateRightNEW(synchronizedThiz);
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
            Node<K, V> r = thiz.right;
            thiz.right = r.left;
            if (thiz.right != null) {
                thiz.right.parent = thiz;
            }

            r.left = thiz;
            thiz.parent = r;

            thiz.height = Math.max(thiz.left == null ? 0 : thiz.left.height, thiz.right == null ? 0 : thiz.right.height) + 1;
            //thiz.recalculateHeightNEW();

            r.height = Math.max(r.left.height, r.right == null ? 0 : r.right.height) + 1;
            //r.recalculateHeightNEW();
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
            Node<K, V> l = thiz.left;
            thiz.left = l.right;
            if (thiz.left != null) {
                thiz.left.parent = thiz;
            }

            l.right = thiz;
            thiz.parent = l;

            //thiz.recalculateHeightNEW();
            thiz.height = Math.max(thiz.left == null ? 0 : thiz.left.height, thiz.right == null ? 0 : thiz.right.height) + 1;

            //l.recalculateHeightNEW();
            l.height = Math.max(l.left == null ? 0 : l.left.height, l.right.height) + 1;
        }


////////////////////////////////////////////////////
    }

    static abstract class AbstractNode<K extends Comparable<K>, V> implements Entry<K, V> {

        private Thread lockOwner;
        private int lockDepth;

        final K key;
        volatile V value;

        public abstract boolean isOverRoot();

        public abstract boolean insertRecursiveNEW3(//String path,
                                                    Node<K, V> parent, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate);

        public abstract int compareThisKeyTo(K keyToInsert);

        public abstract int height();

        private AbstractNode(K key, V value) {
            this.key = key;
            this.value = value;

        }

        int validateNode(K min, K max, boolean skipBalance) {
            try {
                AbstractNode<K, V> node = this;

                AbstractNode<K, V> left;
                AbstractNode<K, V> right;
                K key;
                int storedHeight;
                left = node.left();
                right = node.right();
                key = node.key;
                storedHeight = node.height();

                boolean skipBalanceChilds = false;

                if (this instanceof Node<K, V> thiz) {
                    if (thiz.blockedByBalance.get() > 0) {
                        System.err.println("found blocker: Key " + key + " thiz.blockedByBalance.get() " + thiz.blockedByBalance.get());
                    }
                    if (thiz.blockedByInsert.get() > 0) {
                        System.err.println("found blocker: Key " + key + " thiz.blockedByInsert.get() " + thiz.blockedByInsert.get());
                    }
                }

                if (left != null && key != null &&  left.compareThisKeyTo(key) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als left.key " + left.key);
                }
                if (right != null && key != null &&  right.compareThisKeyTo(key) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als right.key " + right.key);
                }

                if (min != null && key.compareTo(min) <= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht größer als das erlaubte Minimum " + min);
                }
                if (max != null && key.compareTo(max) >= 0) {
                    System.err.println("Sortierfehler: Key " + key + " ist nicht kleiner als das erlaubte Maximum " + max);
                }

                int leftHeightN = left != null ? left.height() : 0;
                int rightHeightN = right != null ? right.height() : 0;

                int leftHeight = left != null ? left.validateNode(min, key, false) : 0;
                int rightHeight = right != null ? right.validateNode(key, max, false) : 0;
                int calculatedHeight = Math.max(leftHeight, rightHeight) + 1;
                int diff = Math.abs(leftHeight - rightHeight);

                if (!skipBalanceChilds && diff > 1) {
                    System.err.println("AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalanceChilds && calculatedHeight != storedHeight) {
                    //System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                    System.err.println("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
                }

                int leftHeightS = left != null ? left.height() : 0;
                int rightHeightS = right != null ? right.height() : 0;
                int calculatedHeightS = Math.max(leftHeightS, rightHeightS) + 1;
                int diffS = Math.abs(leftHeightS - rightHeightS);
                if (!skipBalance && diffS > 1) {
                    System.err.println("2 AVL-Balance-Fehler bei Knoten " + key + ": Linke Höhe = " + leftHeight + ", Rechte Höhe = " + rightHeight);
                }
                if (!skipBalance && calculatedHeightS != storedHeight) {
                    //System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight);
                    System.err.println("2 Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightS + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightS + " stored)");
                }

                return skipBalanceChilds ? storedHeight : calculatedHeight;
            } catch (Exception e) {
                System.err.println("schau an " + e.getMessage());
                throw e;
            }
        }


        abstract AbstractNode<K, V> right();

        abstract AbstractNode<K, V> left();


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

        abstract Node<K, V> find(K keyToFind);


    }

    private static final class EntryChain<K extends Comparable<K>, V> implements Iterable<AvlTree2mfr2Bkp.Entry<K, V>> {

        private EntryChainItem<K, V> first;
        private EntryChainItem<K, V> last;
        private int size;

        private void add(AvlTree2mfr2Bkp.Entry<K, V> entry) {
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
        public Iterator<AvlTree2mfr2Bkp.Entry<K, V>> iterator() {
            return new Iterator<>() {

                private EntryChainItem<K, V> next = AvlTree2mfr2Bkp.EntryChain.this.first;

                @Override
                public boolean hasNext() {
                    return this.next != null;
                }

                @Override
                public AvlTree2mfr2Bkp.Entry<K, V> next() {
                    if (this.next == null) {
                        return null;
                    }
                    AvlTree2mfr2Bkp.Entry<K, V> result = this.next.entry;
                    this.next = this.next.next;
                    return result;
                }

            };
        }

    }

    private static final class EntryChainItem<K extends Comparable<K>, V> {

        private final AvlTree2mfr2Bkp.Entry<K, V> entry;
        private EntryChainItem<K, V> next;

        private EntryChainItem(AvlTree2mfr2Bkp.Entry<K, V> entry) {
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
        void assign(Node<K, V> newNode);
    }




    @FunctionalInterface
    interface Child<K extends Comparable<K>, V> {
        void set();
    }

    static class RootRoot<K extends Comparable<K>, V> extends Node<K, V>{

        private RootRoot(Node<K, V> parent, Node<K, V> left, K key, V value, Node<K, V> right, int height) {
            super(parent, left, key, value, right, height);
        }

        //public int insertRecursiveNEW2(String path, NodeBlocker<K, V> blocker, OperationInt makeThisParentsChild, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

        //    return 0;
        //}

        protected void lockForInsert() {
            super.lockForInsert();
        }

        protected void unlockForInsert() {
            super.blockedByInsert.decrementAndGet();
        }

        @Override
        public int compareThisKeyTo(K keyToInsert) {
            return 1;
        }
    }

    static abstract class AbstractTree<K extends Comparable<K>, V> {

        private final Object rotationLock = new Object();
        //private volatile AbstractNode<K, V> root;
        private volatile RootRoot<K, V> rootroot;


        public AbstractTree() {
            RootRoot rootroot = new RootRoot(null,null, null, null, null, 1);
            rootroot.parent = rootroot;
            this.rootroot = rootroot;
        }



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

        abstract Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2Bkp.ValueFactory<V> valueFactory);



        // NodeBlocker<K,V> blocker,


        public int insertRecursiveNEW(String path, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            Node<K, V> repairStart = insertWithWriteLocks(keyToInsert, valueFactory, valueUpdate);
            if (repairStart != null) {
                Node.repairWithWriteLocks(repairStart);
            }
            return 0;
        }

        public int insertRecursiveNEWmfr(String path, K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {

            // this.rootroot.lockForInsert();
            boolean re =  false;
            while(!re) {
                re = this.rootroot.insertRecursiveNEW3(//path + "+X",
                        this.rootroot, () -> {
                            return -3;
                        }, keyToInsert, valueFactory, valueUpdate);
                if (!re) {
                    //System.out.println("cant insert into root. retry...");
                }
            }
            /*
            int re = this.rootroot.insertRecursiveNEW2(//path + "+X",
                    blocker, () -> {
                synchronized (this) {
                    return -3;
                }
            }, keyToInsert, valueFactory, valueUpdate);

             */
            return 0;
        }



        // Cool
        private Node<K, V> insertWithWriteLocksCool(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            retryInsert: while (true) {
                Node<K, V> current = this.rootroot;
                if (!current.tryLockWrite()) {
                    Node.retryBackoff(++retryCount);
                    continue;
                }
                try {
                    Node<K, V> root = this.rootroot.right;
                    if (root == null) {
                        this.rootroot.right = create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        return null;
                    }

                    if (!root.tryLockWrite()) {
                        Node.retryBackoff(++retryCount);
                        continue;
                    }
                    current.unlockWrite();
                    current = root;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);
                        if (cmp == 0) {
                            current.value = valueUpdate.update(current.value);
                            return null;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;
                            if (left == null) {
                                boolean insertedAsSibling = current.right != null;
                                current.left = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                return insertedAsSibling ? null : current.left;
                            }
                            if (!left.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue retryInsert;
                            }
                            current.unlockWrite();
                            current = left;
                        }
                        else {
                            Node<K, V> right = current.right;
                            if (right == null) {
                                boolean insertedAsSibling = current.left != null;
                                current.right = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                return insertedAsSibling ? null : current.right;
                            }
                            if (!right.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue retryInsert;
                            }
                            current.unlockWrite();
                            current = right;
                        }
                    }
                }
                finally {
                    current.unlockWrite();
                }
            }
        }

        /*
=> CSLM: 7951ms | AVL: 36626ms | SyncTree: 25913ms       [SZENARIO] b) Heavy Insert (0% Read, 100% Write, 0% Delete) | C) Normal Parallel (24 Threads) | Low Collision | prepopulation 10%
=> CSLM: 7908ms | AVL: 21707ms | SyncTree: 24028ms       [SZENARIO] b) Heavy Insert (0% Read, 100% Write, 0% Delete) | C) Normal Parallel (24 Threads) | Low Collision | prepopulation 10%

        */

        // wir bekommen hier mehr balance fehler
        // CoolWithoutRetryRoot this does not help for performance
        private Node<K, V> insertWithWriteLocks(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            retryInsert: while (true) {
                Node<K, V> current = this.rootroot;
                if (!current.tryLockWrite()) {
                    Node.retryBackoff(++retryCount);
                    continue;
                }
                try {
                    Node<K, V> root = this.rootroot.right;
                    if (root == null) {
                        this.rootroot.right = create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        return null;
                    }

                    if (!root.tryLockWrite()) {
                        Node.retryBackoff(++retryCount);
                        continue;
                    }
                    current.unlockWrite();
                    current = root;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);
                        if (cmp == 0) {
                            current.value = valueUpdate.update(current.value);
                            return null;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;
                            if (left == null) {
                                boolean insertedAsSibling = current.right != null;
                                current.left = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                return insertedAsSibling ? null : current.left;
                            }
                            if (!left.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = left;
                        }
                        else {
                            Node<K, V> right = current.right;
                            if (right == null) {
                                boolean insertedAsSibling = current.left != null;
                                current.right = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                return insertedAsSibling ? null : current.right;
                            }
                            if (!right.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = right;
                        }
                    }
                }
                finally {
                    current.unlockWrite();
                }
            }
        }

        //  this does not help for performance
        private Node<K, V> insertWithWriteLocksCoolWithoutRetryRootSiblingEscalate(K keyToInsert, ValueFactory<V> valueFactory, ValueUpdate<V> valueUpdate) {
            int retryCount = 0;
            retryInsert: while (true) {
                Node<K, V> current = this.rootroot;
                if (!current.tryLockWrite()) {
                    Node.retryBackoff(++retryCount);
                    continue;
                }
                try {
                    Node<K, V> root = this.rootroot.right;
                    if (root == null) {
                        this.rootroot.right = create(this.rootroot, keyToInsert, valueFactory);
                        this.rootroot.recalculateHeightLocked();
                        return null;
                    }

                    if (!root.tryLockWrite()) {
                        Node.retryBackoff(++retryCount);
                        continue;
                    }
                    current.unlockWrite();
                    current = root;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);
                        if (cmp == 0) {
                            current.value = valueUpdate.update(current.value);
                            return null;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;
                            if (left == null) {
                                boolean insertedAsSibling = current.right != null;
                                current.left = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                //return insertedAsSibling ? null : current.left;
                                return current.left;
                            }
                            if (!left.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = left;
                        }
                        else {
                            Node<K, V> right = current.right;
                            if (right == null) {
                                boolean insertedAsSibling = current.left != null;
                                current.right = create(current, keyToInsert, valueFactory);
                                current.recalculateHeightLocked();
                                //return insertedAsSibling ? null : current.right;
                                return current.right;
                            }
                            if (!right.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                                continue ;
                            }
                            current.unlockWrite();
                            current = right;
                        }
                    }
                }
                finally {
                    current.unlockWrite();
                }
            }
        }

//
        //  erstaunlich, dass dies hier garnichts bringt, sondern performance-schädlich ist
        // ABER zusammen mit vorzeitigem abbruch repair wirkt das wunder ODER macht alles falsch
        private Node<K, V> insertWithWriteLocksReadLocksAndParentCheck(
                K keyToInsert,
                ValueFactory<V> valueFactory,
                ValueUpdate<V> valueUpdate
        ) {
            int retryCount = 0;

            retryInsert:
            while (true) {
                Node<K, V> current = this.rootroot;
                boolean currentReadLocked = false;

                if (!current.tryLockRead()) {
                    Node.retryBackoff(++retryCount);
                    continue;
                }

                currentReadLocked = true;

                try {
                    Node<K, V> root = this.rootroot.right;

                    if (root == null) {
                        /*
                         * Wir halten aktuell nur den Read-Lock auf rootroot.
                         * Zum Schreiben müssen wir ihn freigeben und den Write-Lock holen.
                         */
                        current.unlockRead();
                        currentReadLocked = false;

                        while (!current.tryLockWrite()) {
                            Node.retryBackoff(++retryCount);
                        }

                        try {
                            /*
                             * Wichtig: Zustand erneut prüfen.
                             * Zwischen unlockRead() und tryLockWrite() kann ein anderer Thread
                             * rootroot.right gesetzt haben.
                             */
                            if (this.rootroot.right == null) {
                                this.rootroot.right = create(this.rootroot, keyToInsert, valueFactory);
                                this.rootroot.recalculateHeightLocked();
                                return null;
                            }
                        } finally {
                            current.unlockWrite();
                        }

                        /*
                         * Jemand anders hat in der Zwischenzeit eingefügt.
                         * Einfach komplett neu starten.
                         */
                        continue retryInsert;
                    }

                    if (!root.tryLockRead()) {
                        Node.retryBackoff(++retryCount);
                        continue retryInsert;
                    }

                    /*
                     * Lock-Kopplung:
                     * Kind ist read-locked, jetzt Parent freigeben.
                     */
                    current.unlockRead();
                    currentReadLocked = false;

                    current = root;
                    currentReadLocked = true;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);

                        if (cmp == 0) {
                            /*
                             * value ändern ist ein Schreibzugriff.
                             * Also Read-Lock freigeben, Write-Lock nehmen, dann erneut prüfen.
                             */
                            current.unlockRead();
                            currentReadLocked = false;

                            while (!current.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                            }

                            try {
                                /*
                                 * Wenn key im Node unveränderlich ist und Nodes nicht entfernt werden,
                                 * reicht diese Prüfung. Bei concurrent delete/rotation wäre mehr nötig.
                                 */
                                if (keyToInsert.compareTo(current.key) == 0) {
                                    current.value = valueUpdate.update(current.value);
                                    return null;
                                }
                            } finally {
                                current.unlockWrite();
                            }

                            /*
                             * Falls sich doch etwas geändert hat: sicherheitshalber neu starten.
                             */
                            continue retryInsert;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;

                            if (left == null) {
                                /*
                                 * Upgrade Read -> Write geht nicht direkt.
                                 * Also Read-Lock freigeben, Write-Lock nehmen, Zustand erneut prüfen.
                                 */
                                Node<K, V> parent = (Node<K, V>) current.parent;
                                Node<K, V> parentParent = (Node<K, V>) parent.parent;
                                Node<K, V> parentParentParent = (Node<K, V>) parentParent.parent;
                                current.unlockRead();
                                currentReadLocked = false;

                                while (!current.tryLockWrite()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                try {
//                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent) {
                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent || ((Node<K, V>)((Node<K, V>) current.parent).parent).parent != parentParentParent){
                                        continue retryInsert;
                                    }
                                    if (current.left == null) {
                                        boolean insertedAsSibling = current.right != null;
                                        current.left = create(current, keyToInsert, valueFactory);
                                        if(current.right == null){
                                            return current.left;
                                        }
                                        else {
                                            //current.recalculateHeightLocked();
                                            return null;//current.left;
                                        }
                                        //current.recalculateHeightLocked();
                                        //return insertedAsSibling ? null : current;// it does not help to start repair at left
                                    }
                                } finally {
                                    current.unlockWrite();
                                }

                                /*
                                 * Ein anderer Thread hat current.left inzwischen gesetzt.
                                 * Wir nehmen den Read-Lock auf current wieder und laufen weiter.
                                 */
                                while (!current.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                currentReadLocked = true;
                                continue;
                            } else {
                                while (!left.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                current.unlockRead();
                                currentReadLocked = false;

                                current = left;
                                currentReadLocked = true;
                            }
                        } else {
                            Node<K, V> right = current.right;

                            if (right == null) {
                                Node<K, V> parent = (Node<K, V>) current.parent;
                                Node<K, V> parentParent = (Node<K, V>) parent.parent;
                                Node<K, V> parentParentParent = (Node<K, V>) parentParent.parent;
                                current.unlockRead();
                                currentReadLocked = false;

                                while (!current.tryLockWrite()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                try {
                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent || ((Node<K, V>)((Node<K, V>) current.parent).parent).parent != parentParentParent) {
                                        continue retryInsert;
                                    }
                                    if (current.right == null) {
                                        //boolean insertedAsSibling = current.left != null;
                                        current.right = create(current, keyToInsert, valueFactory);
                                        if(current.left == null){
                                            return current.right;
                                        }
                                        else {
                                            //current.recalculateHeightLocked();
                                            return null;//current.right;
                                        }
                                        //return insertedAsSibling ? null : current;// it does not help to start repair at right
                                    }
                                } finally {
                                    current.unlockWrite();
                                }

                                /*
                                 * Ein anderer Thread hat current.right inzwischen gesetzt.
                                 * Read-Lock wieder nehmen und weiterlaufen.
                                 */
                                while (!current.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                currentReadLocked = true;
                                continue;
                            } else {
                                while (!right.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                current.unlockRead();
                                currentReadLocked = false;

                                current = right;
                                currentReadLocked = true;
                            }
                        }
                    }
                } finally {
                    if (currentReadLocked) {
                        current.unlockRead();
                    }
                }
            }
        }

        //  ReadLocksAndParentCheckInsertSiblingEscalates
        private Node<K, V> insertWithWriteLocksReadLocksAndParentCheckInsertSiblingEscalates(
                K keyToInsert,
                ValueFactory<V> valueFactory,
                ValueUpdate<V> valueUpdate
        ) {
            int retryCount = 0;

            retryInsert:
            while (true) {
                Node<K, V> current = this.rootroot;
                boolean currentReadLocked = false;

                if (!current.tryLockRead()) {
                    Node.retryBackoff(++retryCount);
                    continue;
                }

                currentReadLocked = true;

                try {
                    Node<K, V> root = this.rootroot.right;

                    if (root == null) {
                        /*
                         * Wir halten aktuell nur den Read-Lock auf rootroot.
                         * Zum Schreiben müssen wir ihn freigeben und den Write-Lock holen.
                         */
                        current.unlockRead();
                        currentReadLocked = false;

                        while (!current.tryLockWrite()) {
                            Node.retryBackoff(++retryCount);
                        }

                        try {
                            /*
                             * Wichtig: Zustand erneut prüfen.
                             * Zwischen unlockRead() und tryLockWrite() kann ein anderer Thread
                             * rootroot.right gesetzt haben.
                             */
                            if (this.rootroot.right == null) {
                                this.rootroot.right = create(this.rootroot, keyToInsert, valueFactory);
                                this.rootroot.recalculateHeightLocked();
                                return null;
                            }
                        } finally {
                            current.unlockWrite();
                        }

                        /*
                         * Jemand anders hat in der Zwischenzeit eingefügt.
                         * Einfach komplett neu starten.
                         */
                        continue retryInsert;
                    }

                    if (!root.tryLockRead()) {
                        Node.retryBackoff(++retryCount);
                        continue retryInsert;
                    }

                    /*
                     * Lock-Kopplung:
                     * Kind ist read-locked, jetzt Parent freigeben.
                     */
                    current.unlockRead();
                    currentReadLocked = false;

                    current = root;
                    currentReadLocked = true;

                    while (true) {
                        int cmp = keyToInsert.compareTo(current.key);

                        if (cmp == 0) {
                            /*
                             * value ändern ist ein Schreibzugriff.
                             * Also Read-Lock freigeben, Write-Lock nehmen, dann erneut prüfen.
                             */
                            current.unlockRead();
                            currentReadLocked = false;

                            while (!current.tryLockWrite()) {
                                Node.retryBackoff(++retryCount);
                            }

                            try {
                                /*
                                 * Wenn key im Node unveränderlich ist und Nodes nicht entfernt werden,
                                 * reicht diese Prüfung. Bei concurrent delete/rotation wäre mehr nötig.
                                 */
                                if (keyToInsert.compareTo(current.key) == 0) {
                                    current.value = valueUpdate.update(current.value);
                                    return null;
                                }
                            } finally {
                                current.unlockWrite();
                            }

                            /*
                             * Falls sich doch etwas geändert hat: sicherheitshalber neu starten.
                             */
                            continue retryInsert;
                        }

                        if (cmp < 0) {
                            Node<K, V> left = current.left;

                            if (left == null) {
                                /*
                                 * Upgrade Read -> Write geht nicht direkt.
                                 * Also Read-Lock freigeben, Write-Lock nehmen, Zustand erneut prüfen.
                                 */
                                Node<K, V> parent = (Node<K, V>) current.parent;
                                Node<K, V> parentParent = (Node<K, V>) parent.parent;
                                Node<K, V> parentParentParent = (Node<K, V>) parentParent.parent;
                                current.unlockRead();
                                currentReadLocked = false;

                                while (!current.tryLockWrite()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                try {
//                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent) {
                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent || ((Node<K, V>)((Node<K, V>) current.parent).parent).parent != parentParentParent){
                                        continue retryInsert;
                                    }
                                    if (current.left == null) {
                                        boolean insertedAsSibling = current.right != null;
                                        current.left = create(current, keyToInsert, valueFactory);
                                        if(current.right == null){
                                            return current.left;
                                        }
                                        else {
                                            //current.recalculateHeightLocked();
                                            return current.left;//null;//
                                        }
                                        //current.recalculateHeightLocked();
                                        //return insertedAsSibling ? null : current;// it does not help to start repair at left
                                    }
                                } finally {
                                    current.unlockWrite();
                                }

                                /*
                                 * Ein anderer Thread hat current.left inzwischen gesetzt.
                                 * Wir nehmen den Read-Lock auf current wieder und laufen weiter.
                                 */
                                while (!current.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                currentReadLocked = true;
                                continue;
                            } else {
                                while (!left.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                current.unlockRead();
                                currentReadLocked = false;

                                current = left;
                                currentReadLocked = true;
                            }
                        } else {
                            Node<K, V> right = current.right;

                            if (right == null) {
                                Node<K, V> parent = (Node<K, V>) current.parent;
                                Node<K, V> parentParent = (Node<K, V>) parent.parent;
                                Node<K, V> parentParentParent = (Node<K, V>) parentParent.parent;
                                current.unlockRead();
                                currentReadLocked = false;

                                while (!current.tryLockWrite()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                try {
                                    if (current.parent != parent || ((Node<K, V>) current.parent).parent != parentParent || ((Node<K, V>)((Node<K, V>) current.parent).parent).parent != parentParentParent) {
                                        continue retryInsert;
                                    }
                                    if (current.right == null) {
                                        //boolean insertedAsSibling = current.left != null;
                                        current.right = create(current, keyToInsert, valueFactory);
                                        if(current.left == null){
                                            return current.right;
                                        }
                                        else {
                                            //current.recalculateHeightLocked();
                                            return current.right;//null;//
                                        }
                                        //return insertedAsSibling ? null : current;// it does not help to start repair at right
                                    }
                                } finally {
                                    current.unlockWrite();
                                }

                                /*
                                 * Ein anderer Thread hat current.right inzwischen gesetzt.
                                 * Read-Lock wieder nehmen und weiterlaufen.
                                 */
                                while (!current.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                currentReadLocked = true;
                                continue;
                            } else {
                                while (!right.tryLockRead()) {
                                    Node.retryBackoff(++retryCount);
                                }

                                current.unlockRead();
                                currentReadLocked = false;

                                current = right;
                                currentReadLocked = true;
                            }
                        }
                    }
                } finally {
                    if (currentReadLocked) {
                        current.unlockRead();
                    }
                }
            }
        }




        public int deleteRecursiveNEW(K keyToDelete) {
            this.rootroot.deleteRecursiveNEW((theSuccessor) -> {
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
            Node<K, V> current = this.rootroot;
            current.lockRead();
            try {
                Node<K, V> root = this.rootroot.right;
                if (root == null) {
                    return null;
                }
                root.lockRead();
                current.unlockRead();
                current = root;

                while (true) {
                    int cmp = keyToFind.compareTo(current.key);
                    if (cmp == 0) {
                        return current.value;
                    }
                    Node<K, V> next = cmp < 0 ? current.left : current.right;
                    if (next == null) {
                        return null;
                    }
                    next.lockRead();
                    current.unlockRead();
                    current = next;
                }
            }
            finally {
                current.unlockRead();
            }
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
            return validateNode(this.rootroot.right, null, null);
        }

        private int validateNode(AbstractNode<K, V> node, K min, K max) {
            try {
                if (node == null) {
                    return 0;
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
                    throw new RuntimeException("Knoten-Metrik 'height' ist inkonsistent bei Key " + key + ": " + calculatedHeight + "!=" + storedHeight + " (stored) -> Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
                }
                if (diff > 1) {
                    throw new RuntimeException("AVL-Balance-Fehler bei Knoten " + key + "(" + node.height() + ") : Linke Höhe = " + leftHeight + " (" + leftHeightN + " stored), Rechte Höhe = " + rightHeight + " (" + rightHeightN + " stored)");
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

    public static final class Set<K extends Comparable<K>> extends AvlTree2mfr2Bkp.AbstractTree<K, K> implements Iterable<K> {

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
        Node<K, K> create(Node<K, K> parent, K keyToInsert, AvlTree2mfr2Bkp.ValueFactory<K> valueFactory) {
            return new Node<>(parent, null, keyToInsert, valueFactory.create(), null, 1);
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
        public Iterator<K> iterator() {
            Iterator<AvlTree2mfr2Bkp.Entry<K, K>> entries = super.snapshotEntries().iterator();
            return new Iterator<>() {

                @Override
                public boolean hasNext() {
                    return entries.hasNext();
                }

                @Override
                public K next() {
                    AvlTree2mfr2Bkp.Entry<K, K> entry = entries.next();
                    if (entry == null) {
                        return null;
                    }
                    return entry.key();
                }

            };
        }

    }

    public static final class Map<K extends Comparable<K>, V> extends AvlTree2mfr2Bkp.AbstractTree<K, V> implements Iterable<AvlTree2mfr2Bkp.Entry<K, V>> {

        public Map() {
        }

        public void insertIntoTree(K keyToInsert, V valueToInsert) {
            if (keyToInsert == null) {
                return;
            }
            //super.insertNEW(keyToInsert, (lr) -> valueToInsert, existing -> valueToInsert);
            super.insertRecursiveNEW("?", keyToInsert, () -> valueToInsert, existing -> valueToInsert);
        }

        public void insertIntoTree(K keyToInsert, AvlTree2mfr2Bkp.ValueFactory<V> valueFactory, AvlTree2mfr2Bkp.ValueUpdate<V> valueUpdate) {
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
        Node<K, V> create(Node<K, V> parent, K keyToInsert, AvlTree2mfr2Bkp.ValueFactory<V> valueFactory) {
            return new Node<K, V>(parent, null, keyToInsert, valueFactory.create(), null, 1);
        }

        @Override
        public Iterator<AvlTree2mfr2Bkp.Entry<K, V>> iterator() {
            return super.snapshotEntries().iterator();
        }

        /**
         * Returns an iterable that iterates over the map entries in descending (reverse in-order) key order.
         *
         * @return an iterable for reverse-order traversal of entries
         */
        public Iterable<AvlTree2mfr2Bkp.Entry<K, V>> reverseIterable() {
            return () -> new ReverseMapIterator<>(this.getRoot());
        }

    }

    /**
     * Iterator over map entries in descending key order.
     *
     * @param <K> key type
     * @param <V> value type
     */
    public static class ReverseMapIterator<K extends Comparable<K>, V> extends ReverseNodeIterator<K, V> implements Iterator<AvlTree2mfr2Bkp.Entry<K, V>> {

        ReverseMapIterator(AbstractNode<K, V> root) {
            super(root);
        }

        /**
         * Returns the next map entry (key/value pair) in descending key order.
         *
         * @return the next entry
         */
        @Override
        public AvlTree2mfr2Bkp.Entry<K, V> next() {
            return super.nextNode();
        }
    }


}





