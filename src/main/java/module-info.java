module org.conetex.runtime.instrument.collection {
    requires java.desktop;
    requires jdk.jshell;
    exports org.conetex.runtime.instrument.collection;
    opens org.conetex.runtime.instrument.collection to org.junit.platform.commons;
    opens legacy to org.junit.platform.commons;
    exports legacy;
}