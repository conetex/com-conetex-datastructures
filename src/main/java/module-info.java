module org.conetex.runtime.instrument.collection {
    requires java.desktop;
    exports org.conetex.runtime.instrument.collection;
    opens org.conetex.runtime.instrument.collection to org.junit.platform.commons;
}