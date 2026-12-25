package io.koraframework.http.server.common.router;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

final class TwoParameterMap extends AbstractMap<String, String> {
    private final String firstKey;
    private final String firstValue;
    private final String secondKey;
    private final String secondValue;

    TwoParameterMap(String firstKey, String firstValue, String secondKey, String secondValue) {
        this.firstKey = firstKey;
        this.firstValue = firstValue;
        this.secondKey = secondKey;
        this.secondValue = secondValue;
    }

    @Override
    public String get(Object key) {
        if (this.firstKey.equals(key)) {
            return this.firstValue;
        }
        return this.secondKey.equals(key) ? this.secondValue : null;
    }

    @Override
    public boolean containsKey(Object key) {
        return this.firstKey.equals(key) || this.secondKey.equals(key);
    }

    @Override
    public int size() {
        return 2;
    }

    @Override
    public Set<Entry<String, String>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<String, String>> iterator() {
                return new Iterator<>() {
                    private int index;

                    @Override
                    public boolean hasNext() {
                        return this.index < 2;
                    }

                    @Override
                    public Entry<String, String> next() {
                        return switch (this.index++) {
                            case 0 -> Map.entry(firstKey, firstValue);
                            case 1 -> Map.entry(secondKey, secondValue);
                            default -> throw new NoSuchElementException();
                        };
                    }
                };
            }

            @Override
            public int size() {
                return 2;
            }
        };
    }
}
