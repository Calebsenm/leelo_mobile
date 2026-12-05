package com.app.leelo.util;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Utilidades para mostrar los idiomas soportados por ML Kit en la UI. */
public final class LanguageCatalog {

    private LanguageCatalog() {
    }

    /** Codigos soportados, ordenados alfabeticamente por nombre visible. */
    @NonNull
    public static List<String> supportedCodes() {
        List<String> codes = new ArrayList<>(OfflineMlKitTranslator.supportedLanguages());
        Collections.sort(codes, Comparator.comparing(LanguageCatalog::displayName, String.CASE_INSENSITIVE_ORDER));
        return codes;
    }

    /** Nombre legible del idioma en el idioma actual del dispositivo. */
    @NonNull
    public static String displayName(@NonNull String code) {
        Locale locale = localeFor(code);
        String name = locale.getDisplayName();
        if (name == null || name.trim().isEmpty() || name.equalsIgnoreCase(code)) {
            return code;
        }
        return name;
    }

    /** Etiqueta para spinners: "Español (es)". */
    @NonNull
    public static String label(@NonNull String code) {
        return displayName(code) + " (" + code + ")";
    }

    @NonNull
    private static Locale localeFor(@NonNull String code) {
        try {
            Locale locale = Locale.forLanguageTag(code);
            if (locale.getLanguage() == null || locale.getLanguage().isEmpty()) {
                return Locale.forLanguageTag("und");
            }
            return locale;
        } catch (Exception e) {
            return Locale.forLanguageTag("und");
        }
    }
}
