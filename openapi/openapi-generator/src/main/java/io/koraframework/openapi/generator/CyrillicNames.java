package io.koraframework.openapi.generator;

import com.ibm.icu.text.Transliterator;

final class CyrillicNames {

    private CyrillicNames() {}

    static String toLatin(String name) {
        for (int i = 0; i < name.length(); i++) {
            if (Character.UnicodeBlock.of(name.charAt(i)).equals(Character.UnicodeBlock.CYRILLIC)) {
                String cyrillicToLatin = "Russian-Latin/BGN";
                Transliterator.getAvailableIDs();
                Transliterator toLatinTrans = Transliterator.getInstance(cyrillicToLatin);
                return toLatinTrans.transliterate(name);
            }
        }

        return name;
    }
}
