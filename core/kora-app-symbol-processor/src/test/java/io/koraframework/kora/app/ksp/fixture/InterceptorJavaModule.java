package io.koraframework.kora.app.ksp.fixture;

import io.koraframework.common.annotation.FactoryModule;
import org.jspecify.annotations.NullUnmarked;

@NullUnmarked
public interface InterceptorJavaModule {
    class TestClass {
        public int initCalls;
    }

    @FactoryModule
    default TestFactory factory() {
        return new TestFactory();
    }

    class TestFactory {
        public TestClass testClass() {
            return new TestClass();
        }
    }
}
