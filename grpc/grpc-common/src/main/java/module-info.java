import org.jspecify.annotations.NullMarked;

@NullMarked
module kora.grpc.common {
    requires transitive kora.logging.common;
    requires transitive io.grpc;

    exports io.koraframework.grpc.common.telemetry;
}
