package io.koraframework.http.client.ok;

import okhttp3.Headers;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import io.koraframework.http.common.header.HttpHeaders;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@NullMarked
public final class OkHttpHeaders implements HttpHeaders {
    private final Headers headers;
    private volatile @Nullable Set<String> names;

    public OkHttpHeaders(Headers headers) {
        this.headers = headers;
    }

    @Nullable
    @Override
    public String getFirst(String name) {
        var values = this.headers.values(name);
        return values.isEmpty() ? null : values.getFirst();
    }

    @Nullable
    @Override
    public List<String> getAll(String name) {
        var values = this.headers.values(name);
        return values.isEmpty() ? null : values;
    }

    @Override
    public boolean has(String key) {
        return this.headers.get(key) != null;
    }

    @Override
    public int size() {
        return this.headers.names().size();
    }

    @Override
    public Set<String> names() {
        var names = this.names;
        if (names == null) {
            var normalizedNames = new LinkedHashSet<String>();
            for (var name : this.headers.names()) {
                normalizedNames.add(name.toLowerCase(Locale.ROOT));
            }
            this.names = names = Collections.unmodifiableSet(normalizedNames);
        }
        return names;
    }

    @Override
    public Iterator<Map.Entry<String, List<String>>> iterator() {
        var i = this.names().iterator();
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return i.hasNext();
            }

            @Override
            public Map.Entry<String, List<String>> next() {
                var header = i.next();
                return Map.entry(header, headers.values(header));
            }
        };
    }
}
