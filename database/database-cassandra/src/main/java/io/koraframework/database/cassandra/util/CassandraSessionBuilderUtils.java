package io.koraframework.database.cassandra.util;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.CqlSessionBuilder;
import com.datastax.oss.driver.api.core.config.ProgrammaticDriverConfigLoaderBuilder;
import com.datastax.oss.driver.internal.core.config.typesafe.DefaultDriverConfigLoader;
import com.datastax.oss.driver.internal.core.config.typesafe.DefaultProgrammaticDriverConfigLoaderBuilder;
import com.datastax.oss.driver.internal.metrics.micrometer.MicrometerMetricsFactory;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import io.koraframework.common.Configurer;
import io.koraframework.database.cassandra.CassandraConfig;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.function.Supplier;

import static com.datastax.oss.driver.api.core.config.DefaultDriverOption.*;

public final class CassandraSessionBuilderUtils {

    private CassandraSessionBuilderUtils() { }

    /**
     * The driver settings come from the Kora config, the driver reads only its own section of application.conf and
     * its reference.conf: resolving the whole file would fail on any reference of the application that is not set.
     */
    private static final Supplier<Config> DRIVER_CONFIG_SUPPLIER = () -> {
        ConfigFactory.invalidateCaches();
        return ConfigFactory.defaultOverrides()
            .withFallback(ConfigFactory.defaultApplication())
            .withFallback(ConfigFactory.defaultReference())
            .withOnlyPath(DefaultDriverConfigLoader.DEFAULT_ROOT_PATH)
            .resolve();
    };

    public static CqlSession build(CassandraConfig config, @Nullable Configurer<ProgrammaticDriverConfigLoaderBuilder> loaderConfigurer, @Nullable Configurer<CqlSessionBuilder> sessionBuilderConfigurer, @Nullable MeterRegistry meterRegistry) {
        var builder = CqlSession.builder();
        var loaderBuilder = (ProgrammaticDriverConfigLoaderBuilder) new DefaultProgrammaticDriverConfigLoaderBuilder(DRIVER_CONFIG_SUPPLIER, DefaultDriverConfigLoader.DEFAULT_ROOT_PATH);
        loaderBuilder.withStringList(CONTACT_POINTS, config.basic().contactPoints());
        builder.withKeyspace(config.basic().sessionKeyspace());
        if (config.auth() != null) {
            builder.withAuthCredentials(config.auth().login(), config.auth().password());
        }
        if (config.basic().dc() != null) {
            builder.withLocalDatacenter(config.basic().dc());
        }

        setBasicOptions(loaderBuilder, config.basic());
        setAdvancedOptions(loaderBuilder, config.advanced());

        if (config.profiles() != null) {
            config.profiles().forEach((profileName, profileConfig) -> setProfile(builder, loaderBuilder, profileName, profileConfig.basic(), profileConfig.advanced()));
        }

        applyOverridable(loaderBuilder, config.basic(), config.advanced());
        if (config.telemetry().metrics().driverMetrics()) {
            loaderBuilder.withString(METRICS_FACTORY_CLASS, MicrometerMetricsFactory.class.getCanonicalName());
            builder.withMetricRegistry(meterRegistry);
        }
        if (loaderConfigurer != null) {
            builder.withConfigLoader(loaderConfigurer.configure(loaderBuilder).build());
        } else {
            builder.withConfigLoader(loaderBuilder.build());
        }
        if (sessionBuilderConfigurer != null) {
            return sessionBuilderConfigurer.configure(builder).build();
        } else {
            return builder.build();
        }
    }

    private static void setBasicOptions(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Basic config) {
        if (config.sessionName() != null) builder.withString(SESSION_NAME, config.sessionName());

        if (config.cloud() != null && config.cloud().secureConnectBundle() != null) builder.withString(CLOUD_SECURE_CONNECT_BUNDLE, config.cloud().secureConnectBundle());
    }

    private static void setAdvancedOptions(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced config) {
        if (config == null) return;

        if (config.sessionLeak() != null && config.sessionLeak().threshold() != null) builder.withInt(SESSION_LEAK_THRESHOLD, config.sessionLeak().threshold());

        if (config.connection() != null) {
            applyConnectionConfig(builder, config.connection());
        }

        if (config.reconnectOnInit() != null) builder.withBoolean(RECONNECT_ON_INIT, config.reconnectOnInit());

        if (config.reconnectionPolicy() != null) {
            if (config.reconnectionPolicy().baseDelay() != null) builder.withDuration(RECONNECTION_BASE_DELAY, config.reconnectionPolicy().baseDelay());
            if (config.reconnectionPolicy().maxDelay() != null) builder.withDuration(RECONNECTION_MAX_DELAY, config.reconnectionPolicy().maxDelay());
        }

        if (config.sslEngineFactory() != null) {
            applySslEngineFactoryConfig(builder, config.sslEngineFactory());
        }

        if (config.timestampGenerator() != null) {
            applyTimestampGeneratorConfig(builder, config.timestampGenerator());
        }


        if (config.resolveContactPoints() != null) builder.withBoolean(RESOLVE_CONTACT_POINTS, config.resolveContactPoints());

        if (config.protocol() != null) {
            applyProtocolConfig(builder, config.protocol());
        }

        if (config.request() != null && config.request().warnIfSetKeyspace() != null) builder.withBoolean(REQUEST_WARN_IF_SET_KEYSPACE, config.request().warnIfSetKeyspace());

        if (config.metrics() != null && config.metrics().idGenerator() != null) {
            var idGenerator = config.metrics().idGenerator();
            builder.withString(METRICS_ID_GENERATOR_CLASS, idGenerator.name());
            if (idGenerator.prefix() != null) {
                builder.withString(METRICS_ID_GENERATOR_PREFIX, idGenerator.prefix());
            }
        }

        if (config.metrics() != null) {
            builder.withBoolean(METRICS_GENERATE_AGGREGABLE_HISTOGRAMS, config.metrics().publishPercentileHistogram());
        }
        if (config.metrics() != null && config.metrics().session() != null) {
            applyMetricsSessionConfig(builder, config.metrics().session());
        }

        if (config.metrics() != null && config.metrics().node() != null) {
            applyMetricsNodeConfig(builder, config.metrics().node());
        }

        if (config.socket() != null) {
            applySocketConfig(builder, config.socket());
        }
        if (config.heartbeat() != null) {
            applyHeartbeatConfig(builder, config.heartbeat());
        }
        if (config.metadata() != null) {
            applyMetadataConfig(builder, config.metadata());
        }
        if (config.controlConnection() != null) {
            applyControlConnection(builder, config.controlConnection());
        }
        if (config.preparedStatements() != null) {
            applyPreparedStatementsConf(builder, config.preparedStatements());
        }

        if (config.netty() != null) {
            applyNettyConfig(builder, config.netty());
        }

        if (config.coalescer() != null && config.coalescer().rescheduleInterval() != null) {
            builder.withDuration(COALESCER_INTERVAL, config.coalescer().rescheduleInterval());
        }

        if (config.throttler() != null) {
            var throttler = config.throttler();
            if (throttler.throttlerClass() != null) builder.withString(REQUEST_THROTTLER_CLASS, throttler.throttlerClass());
            if (throttler.maxConcurrentRequests() != null) builder.withInt(REQUEST_THROTTLER_MAX_CONCURRENT_REQUESTS, throttler.maxConcurrentRequests());
            if (throttler.maxRequestsPerSecond() != null) builder.withInt(REQUEST_THROTTLER_MAX_REQUESTS_PER_SECOND, throttler.maxRequestsPerSecond());
            if (throttler.maxQueueSize() != null) builder.withInt(REQUEST_THROTTLER_MAX_QUEUE_SIZE, throttler.maxQueueSize());
            if (throttler.drainInterval() != null) builder.withDuration(REQUEST_THROTTLER_DRAIN_INTERVAL, throttler.drainInterval());
        }
    }

    private static void applyMetricsNodeConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.MetricsConfig.NodeConfig node) {
        if (node.enabled() != null && !node.enabled().isEmpty()) builder.withStringList(METRICS_NODE_ENABLED, node.enabled());
        if (node.cqlMessages() != null) {
            if (node.cqlMessages().highestLatency() != null) builder.withDuration(METRICS_NODE_CQL_MESSAGES_HIGHEST, node.cqlMessages().highestLatency());
            if (node.cqlMessages().lowestLatency() != null) builder.withDuration(METRICS_NODE_CQL_MESSAGES_LOWEST, node.cqlMessages().lowestLatency());
            if (node.cqlMessages().refreshInterval() != null && !node.cqlMessages().refreshInterval().isZero())
                builder.withDuration(METRICS_NODE_CQL_MESSAGES_INTERVAL, node.cqlMessages().refreshInterval());
            if (node.cqlMessages().significantDigits() != null) {
                builder.withInt(METRICS_NODE_CQL_MESSAGES_DIGITS, node.cqlMessages().significantDigits());
            } else {
                builder.without(METRICS_NODE_CQL_MESSAGES_DIGITS);
            }
            if (node.cqlMessages().slo() != null && node.cqlMessages().slo().length > 0) {
                builder.withDurationList(METRICS_NODE_CQL_MESSAGES_SLO, Arrays.asList(node.cqlMessages().slo()));
            }
        }
    }

    private static void applyMetricsSessionConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.MetricsConfig.SessionConfig session) {
        if (session.enabled() != null && !session.enabled().isEmpty()) builder.withStringList(METRICS_SESSION_ENABLED, session.enabled());
        if (session.cqlRequests() != null) {
            if (session.cqlRequests().highestLatency() != null) builder.withDuration(METRICS_SESSION_CQL_REQUESTS_HIGHEST, session.cqlRequests().highestLatency());
            if (session.cqlRequests().lowestLatency() != null) builder.withDuration(METRICS_SESSION_CQL_REQUESTS_LOWEST, session.cqlRequests().lowestLatency());
            if (session.cqlRequests().refreshInterval() != null) builder.withDuration(METRICS_SESSION_CQL_REQUESTS_INTERVAL, session.cqlRequests().refreshInterval());
            if (session.cqlRequests().significantDigits() != null) {
                builder.withInt(METRICS_SESSION_CQL_REQUESTS_DIGITS, session.cqlRequests().significantDigits());
            } else {
                builder.without(METRICS_SESSION_CQL_REQUESTS_DIGITS);
            }
            if (session.cqlRequests().slo() != null && session.cqlRequests().slo().length > 0) {
                builder.withDurationList(METRICS_SESSION_CQL_REQUESTS_SLO, Arrays.asList(session.cqlRequests().slo()));
            }
        }
        if (session.throttlingDelay() != null) {
            if (session.throttlingDelay().highestLatency() != null) builder.withDuration(METRICS_SESSION_THROTTLING_HIGHEST, session.throttlingDelay().highestLatency());
            if (session.throttlingDelay().lowestLatency() != null) builder.withDuration(METRICS_SESSION_THROTTLING_LOWEST, session.throttlingDelay().lowestLatency());
            if (session.throttlingDelay().refreshInterval() != null) builder.withDuration(METRICS_SESSION_THROTTLING_INTERVAL, session.throttlingDelay().refreshInterval());
            if (session.throttlingDelay().significantDigits() != null) {
                builder.withInt(METRICS_SESSION_THROTTLING_DIGITS, session.throttlingDelay().significantDigits());
            } else {
                builder.without(METRICS_SESSION_THROTTLING_DIGITS);
            }
            if (session.throttlingDelay().slo() != null && session.throttlingDelay().slo().length > 0) {
                builder.withDurationList(METRICS_SESSION_THROTTLING_SLO, Arrays.asList(session.throttlingDelay().slo()));
            }
        }
    }

    private static void applyProtocolConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.ProtocolConfig protocol) {
        if (protocol.version() != null) builder.withString(PROTOCOL_VERSION, protocol.version());
        if (protocol.compression() != null) builder.withString(PROTOCOL_COMPRESSION, protocol.compression());
        if (protocol.maxFrameLength() != null) builder.withLong(PROTOCOL_MAX_FRAME_LENGTH, protocol.maxFrameLength());
    }

    private static void applyTimestampGeneratorConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.TimestampGeneratorConfig timestampGenerator) {
        if (timestampGenerator.driftWarning() != null && timestampGenerator.driftWarning().threshold() != null)
            builder.withDuration(TIMESTAMP_GENERATOR_DRIFT_WARNING_THRESHOLD, timestampGenerator.driftWarning().threshold());
        if (timestampGenerator.driftWarning() != null && timestampGenerator.driftWarning().interval() != null)
            builder.withDuration(TIMESTAMP_GENERATOR_DRIFT_WARNING_INTERVAL, timestampGenerator.driftWarning().interval());
        if (timestampGenerator.forceJavaClock() != null) builder.withBoolean(TIMESTAMP_GENERATOR_FORCE_JAVA_CLOCK, timestampGenerator.forceJavaClock());
    }

    private static void applySslEngineFactoryConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.SslEngineFactoryConfig sslEngineFactory) {
        if (sslEngineFactory.cipherSuites() != null) builder.withStringList(SSL_CIPHER_SUITES, sslEngineFactory.cipherSuites());
        if (sslEngineFactory.hostnameValidation() != null) builder.withBoolean(SSL_HOSTNAME_VALIDATION, sslEngineFactory.hostnameValidation());
        if (sslEngineFactory.truststorePath() != null) builder.withString(SSL_TRUSTSTORE_PATH, sslEngineFactory.truststorePath());
        if (sslEngineFactory.truststorePassword() != null) builder.withString(SSL_TRUSTSTORE_PASSWORD, sslEngineFactory.truststorePassword());
        if (sslEngineFactory.keystorePath() != null) builder.withString(SSL_KEYSTORE_PATH, sslEngineFactory.keystorePath());
        if (sslEngineFactory.keystorePassword() != null) builder.withString(SSL_KEYSTORE_PASSWORD, sslEngineFactory.keystorePassword());
    }

    private static void applyConnectionConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.ConnectionConfig connection) {
        if (connection.connectTimeout() != null) builder.withDuration(CONNECTION_CONNECT_TIMEOUT, connection.connectTimeout());
        if (connection.initQueryTimeout() != null) builder.withDuration(CONNECTION_INIT_QUERY_TIMEOUT, connection.initQueryTimeout());
        if (connection.setKeyspaceTimeout() != null) builder.withDuration(CONNECTION_SET_KEYSPACE_TIMEOUT, connection.setKeyspaceTimeout());
        if (connection.pool() != null && connection.pool().localSize() != null) builder.withInt(CONNECTION_POOL_LOCAL_SIZE, connection.pool().localSize());
        if (connection.pool() != null && connection.pool().remoteSize() != null) builder.withInt(CONNECTION_POOL_REMOTE_SIZE, connection.pool().remoteSize());
        if (connection.maxRequestsPerConnection() != null) builder.withInt(CONNECTION_MAX_REQUESTS, connection.maxRequestsPerConnection());
        if (connection.maxOrphanRequests() != null) builder.withInt(CONNECTION_MAX_ORPHAN_REQUESTS, connection.maxOrphanRequests());
        if (connection.warnOnInitError() != null) builder.withBoolean(CONNECTION_WARN_INIT_ERROR, connection.warnOnInitError());
    }

    private static void applyNettyConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.NettyConfig netty) {
        if (netty.daemon() != null) builder.withBoolean(NETTY_DAEMON, netty.daemon());

        if (netty.ioGroup() != null) {
            if (netty.ioGroup().size() != null) builder.withInt(NETTY_IO_SIZE, netty.ioGroup().size());
            if (netty.ioGroup().shutdown() != null) {
                if (netty.ioGroup().shutdown().timeout() != null) builder.withInt(NETTY_IO_SHUTDOWN_TIMEOUT, netty.ioGroup().shutdown().timeout());
                if (netty.ioGroup().shutdown().quietPeriod() != null) builder.withInt(NETTY_IO_SHUTDOWN_QUIET_PERIOD, netty.ioGroup().shutdown().quietPeriod());
                if (netty.ioGroup().shutdown().unit() != null) builder.withString(NETTY_IO_SHUTDOWN_UNIT, netty.ioGroup().shutdown().unit());
            }
        }

        if (netty.adminGroup() != null) {
            if (netty.adminGroup().size() != null) builder.withInt(NETTY_ADMIN_SIZE, netty.adminGroup().size());
            if (netty.adminGroup().shutdown() != null) {
                if (netty.adminGroup().shutdown().timeout() != null) builder.withInt(NETTY_ADMIN_SHUTDOWN_TIMEOUT, netty.adminGroup().shutdown().timeout());
                if (netty.adminGroup().shutdown().quietPeriod() != null) builder.withInt(NETTY_ADMIN_SHUTDOWN_QUIET_PERIOD, netty.adminGroup().shutdown().quietPeriod());
                if (netty.adminGroup().shutdown().unit() != null) builder.withString(NETTY_ADMIN_SHUTDOWN_UNIT, netty.adminGroup().shutdown().unit());
            }
        }

        if (netty.timer() != null) {
            if (netty.timer().tickDuration() != null) builder.withDuration(NETTY_TIMER_TICK_DURATION, netty.timer().tickDuration());
            if (netty.timer().ticksPerWheel() != null) builder.withInt(NETTY_TIMER_TICKS_PER_WHEEL, netty.timer().ticksPerWheel());
        }
    }

    private static void applyPreparedStatementsConf(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.PreparedStatementsConfig preparedStatements) {
        if (preparedStatements.reprepareOnUp() != null) {
            if (preparedStatements.reprepareOnUp().enabled() != null) builder.withBoolean(REPREPARE_ENABLED, preparedStatements.reprepareOnUp().enabled());
            if (preparedStatements.reprepareOnUp().checkSystemTable() != null) builder.withBoolean(REPREPARE_CHECK_SYSTEM_TABLE, preparedStatements.reprepareOnUp().checkSystemTable());
            if (preparedStatements.reprepareOnUp().maxStatements() != null) builder.withInt(REPREPARE_MAX_STATEMENTS, preparedStatements.reprepareOnUp().maxStatements());
            if (preparedStatements.reprepareOnUp().maxParallelism() != null) builder.withInt(REPREPARE_MAX_PARALLELISM, preparedStatements.reprepareOnUp().maxParallelism());
            if (preparedStatements.reprepareOnUp().timeout() != null) builder.withDuration(REPREPARE_TIMEOUT, preparedStatements.reprepareOnUp().timeout());
        }

        if (preparedStatements.preparedCache() != null && preparedStatements.preparedCache().weakValues() != null)
            builder.withBoolean(PREPARED_CACHE_WEAK_VALUES, preparedStatements.preparedCache().weakValues());
    }

    private static void applyControlConnection(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.ControlConnectionConfig controlConnection) {
        if (controlConnection.timeout() != null) builder.withDuration(CONTROL_CONNECTION_TIMEOUT, controlConnection.timeout());
        if (controlConnection.schemaAgreement() != null) {
            if (controlConnection.schemaAgreement().interval() != null) builder.withDuration(CONTROL_CONNECTION_AGREEMENT_INTERVAL, controlConnection.schemaAgreement().interval());
            if (controlConnection.schemaAgreement().timeout() != null) builder.withDuration(CONTROL_CONNECTION_AGREEMENT_TIMEOUT, controlConnection.schemaAgreement().timeout());
            if (controlConnection.schemaAgreement().warnOnFailure() != null) builder.withBoolean(CONTROL_CONNECTION_AGREEMENT_WARN, controlConnection.schemaAgreement().warnOnFailure());
        }
    }

    private static void applyHeartbeatConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.HeartBeatConfig heartbeat) {
        if (heartbeat.interval() != null) builder.withDuration(HEARTBEAT_INTERVAL, heartbeat.interval());
        if (heartbeat.timeout() != null) builder.withDuration(HEARTBEAT_TIMEOUT, heartbeat.timeout());
    }

    private static void applySocketConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.SocketConfig socket) {
        if (socket.tcpNoDelay() != null) builder.withBoolean(SOCKET_TCP_NODELAY, socket.tcpNoDelay());
        if (socket.keepAlive() != null) builder.withBoolean(SOCKET_KEEP_ALIVE, socket.keepAlive());
        if (socket.reuseAddress() != null) builder.withBoolean(SOCKET_REUSE_ADDRESS, socket.reuseAddress());
        if (socket.lingerInterval() != null) builder.withInt(SOCKET_LINGER_INTERVAL, socket.lingerInterval());
        if (socket.receiveBufferSize() != null) builder.withInt(SOCKET_RECEIVE_BUFFER_SIZE, socket.receiveBufferSize());
        if (socket.sendBufferSize() != null) builder.withInt(SOCKET_SEND_BUFFER_SIZE, socket.sendBufferSize());
    }

    private static void applyMetadataConfig(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Advanced.MetadataConfig metadata) {
        if (metadata.topologyEventDebouncer() != null) {
            if (metadata.topologyEventDebouncer().window() != null) builder.withDuration(METADATA_TOPOLOGY_WINDOW, metadata.topologyEventDebouncer().window());
            if (metadata.topologyEventDebouncer().maxEvents() != null) builder.withInt(METADATA_TOPOLOGY_MAX_EVENTS, metadata.topologyEventDebouncer().maxEvents());
        }

        if (metadata.schema() != null) {
            if (metadata.schema().enabled() != null) builder.withBoolean(METADATA_SCHEMA_ENABLED, metadata.schema().enabled());
            if (metadata.schema().refreshedKeyspaces() != null) builder.withStringList(METADATA_SCHEMA_REFRESHED_KEYSPACES, metadata.schema().refreshedKeyspaces());
            if (metadata.schema().requestTimeout() != null) builder.withDuration(METADATA_SCHEMA_REQUEST_TIMEOUT, metadata.schema().requestTimeout());
            if (metadata.schema().requestPageSize() != null) builder.withInt(METADATA_SCHEMA_REQUEST_PAGE_SIZE, metadata.schema().requestPageSize());
            if (metadata.schema().debouncer() != null && metadata.schema().debouncer().window() != null) builder.withDuration(METADATA_SCHEMA_WINDOW, metadata.schema().debouncer().window());
            if (metadata.schema().debouncer() != null && metadata.schema().debouncer().maxEvents() != null) builder.withInt(METADATA_SCHEMA_MAX_EVENTS, metadata.schema().debouncer().maxEvents());
        }

        if (metadata.tokenMapEnabled() != null) builder.withBoolean(METADATA_TOKEN_MAP_ENABLED, metadata.tokenMapEnabled());
    }

    private static void setProfile(CqlSessionBuilder builder, ProgrammaticDriverConfigLoaderBuilder loaderBuilder, String profileName, CassandraConfig.Basic basic, CassandraConfig.Advanced advanced) {
        loaderBuilder.startProfile(profileName);
        if (basic.dc() != null) builder.withLocalDatacenter(profileName, basic.dc());
        applyOverridable(loaderBuilder, basic, advanced);
        loaderBuilder.endProfile();
    }

    private static void applyOverridable(ProgrammaticDriverConfigLoaderBuilder builder, CassandraConfig.Basic basic, CassandraConfig.Advanced advanced) {
        if (basic.request() != null) {
            if (basic.request().timeout() != null) builder.withDuration(REQUEST_TIMEOUT, basic.request().timeout());
            if (basic.request().consistency() != null) builder.withString(REQUEST_CONSISTENCY, basic.request().consistency());
            if (basic.request().pageSize() != null) builder.withInt(REQUEST_PAGE_SIZE, basic.request().pageSize());
            if (basic.request().serialConsistency() != null) builder.withString(REQUEST_SERIAL_CONSISTENCY, basic.request().serialConsistency());
            if (basic.request().defaultIdempotence() != null) builder.withBoolean(REQUEST_DEFAULT_IDEMPOTENCE, basic.request().defaultIdempotence());
        }

        if (basic.loadBalancingPolicy() != null && basic.loadBalancingPolicy().slowReplicaAvoidance() != null)
            builder.withBoolean(LOAD_BALANCING_POLICY_SLOW_AVOIDANCE, basic.loadBalancingPolicy().slowReplicaAvoidance());

        if (advanced != null) {
            if (advanced.loadBalancingPolicy() != null) {
                if (advanced.loadBalancingPolicy().dcFailover() != null && advanced.loadBalancingPolicy().dcFailover().maxNodesPerRemoveDc() != null)
                    builder.withInt(LOAD_BALANCING_DC_FAILOVER_MAX_NODES_PER_REMOTE_DC, advanced.loadBalancingPolicy().dcFailover().maxNodesPerRemoveDc());
                if (advanced.loadBalancingPolicy().dcFailover() != null && advanced.loadBalancingPolicy().dcFailover().allowForLocalConsistencyLevels() != null)
                    builder.withBoolean(LOAD_BALANCING_DC_FAILOVER_ALLOW_FOR_LOCAL_CONSISTENCY_LEVELS, advanced.loadBalancingPolicy().dcFailover().allowForLocalConsistencyLevels());
            }

            if (advanced.request() != null && advanced.request().trace() != null) {
                if (advanced.request().trace().consistency() != null) builder.withString(REQUEST_TRACE_CONSISTENCY, advanced.request().trace().consistency());
                if (advanced.request().trace().attempts() != null) builder.withInt(REQUEST_TRACE_ATTEMPTS, advanced.request().trace().attempts());
                if (advanced.request().trace().interval() != null) builder.withDuration(REQUEST_TRACE_INTERVAL, advanced.request().trace().interval());
            }
            if (advanced.request() != null && advanced.request().logWarnings() != null) builder.withBoolean(REQUEST_LOG_WARNINGS, advanced.request().logWarnings());
            if (advanced.preparedStatements() != null && advanced.preparedStatements().prepareOnAllNodes() != null)
                builder.withBoolean(PREPARE_ON_ALL_NODES, advanced.preparedStatements().prepareOnAllNodes());
        }
    }
}
