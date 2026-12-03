module org.conetex.runtime.instrument.collection.test {
    requires org.conetex.runtime.instrument.collection;
    requires org.junit.jupiter.api;
    requires org.junit.platform.commons;
    requires org.eclipse.collections.api;
    requires org.eclipse.collections.impl;

    // allow JUnit to reflect into the test classes in these test packages
    opens org.conetex.runtime.instrument.collection.test
            to org.junit.platform.commons, org.junit.jupiter.api;

    opens org.conetex.runtime.instrument.collection.analysis
            to org.junit.platform.commons, org.junit.jupiter.api;

    opens org.conetex.runtime.instrument.collection.benchmark
            to org.junit.jupiter.api, org.junit.platform.commons;
}