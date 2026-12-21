package ru.tinkoff.kora.kora.app.ksp.fixture;

public interface InterceptorJavaModule {
    class TestClass {
        public int initCalls;
    }

    default TestClass testClass() {
        return new TestClass();
    }
}
