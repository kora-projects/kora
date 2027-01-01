package io.koraframework.cache.caffeine;

import com.github.benmanes.caffeine.cache.Cache;
import io.koraframework.cache.caffeine.telemetry.CaffeineCacheObservation;
import io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetry;
import io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetryFactory;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.koraframework.cache.caffeine.telemetry.CaffeineCacheTelemetry.Operation.*;

@NullMarked
public abstract class AbstractCaffeineCache<K, V> implements CaffeineCache<K, V> {

    private final Cache<K, V> caffeine;
    private final CaffeineCacheTelemetry telemetry;
    private final boolean enabled;

    protected AbstractCaffeineCache(String cacheConfigPath,
                                    CaffeineCacheConfig config,
                                    CaffeineCacheFactory factory,
                                    CaffeineCacheTelemetryFactory telemetryFactory) {
        this.caffeine = factory.build(cacheConfigPath, config);
        this.telemetry = telemetryFactory.get(cacheConfigPath, getClass(), config.telemetry());
        this.enabled = config.enabled();
    }

    @Override
    @Nullable
    public V get(K key) {
        if (key == null) {
            return null;
        }
        if (!enabled) {
            return null;
        }

        var observation = this.telemetry.observe(GET);
        observation.observeKey(key);
        return observed(observation, () -> {
            var value = caffeine.getIfPresent(key);
            observation.observeValue(value);
            return value;
        });
    }

    @Override
    public Map<K, V> get(Collection<K> keys) {
        if (keys == null || keys.isEmpty()) {
            return Collections.emptyMap();
        }
        if (!enabled) {
            return Collections.emptyMap();
        }

        var observation = this.telemetry.observe(GET_MANY);
        observation.observeKeys(keys);
        return observed(observation, () -> {
            var values = caffeine.getAllPresent(keys);
            observation.observeValues(values);
            return values;
        });
    }

    @Override
    public Map<K, V> getAll() {
        if (!enabled) {
            return Collections.emptyMap();
        }

        var observation = this.telemetry.observe(GET_ALL);
        return observed(observation, () -> {
            var values = Collections.unmodifiableMap(caffeine.asMap());
            observation.observeValues(values);
            return values;
        });
    }

    @Override
    public V computeIfAbsent(K key, Function<K, @Nullable V> mappingFunction) {
        if (key == null) {
            return mappingFunction.apply(key);
        }
        if (!enabled) {
            return mappingFunction.apply(key);
        }

        var observation = this.telemetry.observe(COMPUTE_IF_ABSENT);
        observation.observeKey(key);
        return observed(observation, () -> {
            var value = caffeine.get(key, mappingFunction);
            observation.observeValue(value);
            return value;
        });
    }

    @SuppressWarnings("unchecked")
    @Override
    public Map<K, V> computeIfAbsent(Collection<K> keys, Function<Set<K>, Map<K, V>> mappingFunction) {
        if (keys == null || keys.isEmpty()) {
            return mappingFunction.apply(Collections.emptySet());
        }
        if (!enabled) {
            return mappingFunction.apply(Set.copyOf(keys));
        }

        var observation = this.telemetry.observe(COMPUTE_IF_ABSENT_MANY);
        observation.observeKeys(keys);
        return observed(observation, () -> {
            var value = caffeine.getAll(keys, ks -> mappingFunction.apply((Set<K>) ks));
            if (value == null) {
                value = Collections.emptyMap();
            }
            observation.observeValues(value);
            return value;
        });
    }

    public V put(K key, V value) {
        if (key == null || value == null) {
            return value;
        }
        if (!enabled) {
            return value;
        }

        var observation = this.telemetry.observe(PUT);
        observation.observeKey(key);
        observation.observeValue(value);
        return observed(observation, () -> {
            caffeine.put(key, value);
            return value;
        });
    }

    @Override
    public Map<K, V> put(Map<K, V> keyAndValues) {
        if (keyAndValues == null || keyAndValues.isEmpty()) {
            return Collections.emptyMap();
        }
        if (!enabled) {
            return keyAndValues;
        }

        var observation = this.telemetry.observe(PUT_MANY);
        observation.observeKeys(keyAndValues.keySet());
        observation.observeValues(keyAndValues);
        return observed(observation, () -> {
            caffeine.putAll(keyAndValues);
            return keyAndValues;
        });
    }

    @Override
    public void invalidate(K key) {
        if (key == null) {
            return;
        }
        if (!enabled) {
            return;
        }

        var observation = this.telemetry.observe(INVALIDATE);
        observation.observeKey(key);
        observed(observation, () -> {
            caffeine.invalidate(key);
            return null;
        });
    }

    @Override
    public void invalidate(Collection<K> keys) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        if (!enabled) {
            return;
        }

        var observation = this.telemetry.observe(INVALIDATE_MANY);
        observation.observeKeys(keys);
        observed(observation, () -> {
            caffeine.invalidateAll(keys);
            return null;
        });
    }

    @Override
    public void invalidateAll() {
        if (!enabled) {
            return;
        }

        var observation = this.telemetry.observe(INVALIDATE_ALL);
        observed(observation, () -> {
            observation.observeKeys(List.of());
            caffeine.invalidateAll();
            return null;
        });
    }

    private static <T extends @Nullable Object> T observed(CaffeineCacheObservation observation, Supplier<T> operation) {
        try {
            return operation.get();
        } catch (Exception e) {
            observation.observeError(e);
            throw e;
        } finally {
            observation.end();
        }
    }
}
