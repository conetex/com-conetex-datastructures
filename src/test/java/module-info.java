module org.conetex.runtime.instrument.collection.test {
    requires org.conetex.runtime.instrument.collection;
    requires org.junit.jupiter.api;
    requires org.junit.platform.commons;

    // allow JUnit to reflect into the test classes in this test module
    opens org.conetex.runtime.instrument.collection.test to org.junit.platform.commons, org.junit.jupiter.api;
}

