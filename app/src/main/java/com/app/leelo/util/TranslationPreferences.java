package com.app.leelo.util;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Preferencias de la traduccion offline.
 *
 * <p>Guarda el <b>idioma a aprender</b> elegido por el usuario al iniciar la app
 * (idioma origen de los textos) y el idioma destino de la traduccion. No hay claves
 * API ni proveedores: la traduccion es 100% offline con ML Kit.</p>
 */
public class TranslationPreferences {

    private static final String PREFS_NAME = "leelo_translation_prefs";
    private static final String KEY_LEARNED_LANGUAGE = "learned_language";
    private static final String KEY_TARGET_LANGUAGE = "target_language";

    /** Idioma a aprender por defecto (la app lee textos en ingles). */
    public static final String DEFAULT_LEARNED_LANGUAGE = "en";
    /** Idioma destino por defecto (app en espanol). */
    public static final String DEFAULT_TARGET_LANGUAGE = "es";

    private static volatile TranslationPreferences instance;
    private final SharedPreferences prefs;

    private TranslationPreferences(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static TranslationPreferences getInstance(Context context) {
        if (instance == null) {
            synchronized (TranslationPreferences.class) {
                if (instance == null) {
                    instance = new TranslationPreferences(context);
                }
            }
        }
        return instance;
    }

    /** Codigo ML Kit del idioma que el usuario quiere aprender (origen de los textos). */
    public String getLearnedLanguage() {
        String value = prefs.getString(KEY_LEARNED_LANGUAGE, DEFAULT_LEARNED_LANGUAGE);
        return value == null || value.trim().isEmpty() ? DEFAULT_LEARNED_LANGUAGE : value.trim();
    }

    public void setLearnedLanguage(String code) {
        if (code == null || code.trim().isEmpty()) {
            prefs.edit().remove(KEY_LEARNED_LANGUAGE).apply();
        } else {
            prefs.edit().putString(KEY_LEARNED_LANGUAGE, code.trim()).apply();
        }
    }

    /** Idioma destino de la traduccion. Por defecto espanol. */
    public String getTargetLanguage() {
        String value = prefs.getString(KEY_TARGET_LANGUAGE, "");
        if (value != null && !value.trim().isEmpty()) {
            return value.trim();
        }
        return defaultTargetFor(getLearnedLanguage());
    }

    public void setTargetLanguage(String code) {
        if (code == null || code.trim().isEmpty()) {
            prefs.edit().remove(KEY_TARGET_LANGUAGE).apply();
        } else {
            prefs.edit().putString(KEY_TARGET_LANGUAGE, code.trim()).apply();
        }
    }

    /** Destino efectivo, garantizando que no sea igual al idioma a aprender. */
    public String getResolvedTargetLanguage() {
        String target = getTargetLanguage();
        if (target.equalsIgnoreCase(getLearnedLanguage())) {
            return defaultTargetFor(getLearnedLanguage());
        }
        return target;
    }

    /** Idioma destino sensato: espanol, o ingles si se aprende espanol. */
    public static String defaultTargetFor(String learnedLanguage) {
        if (learnedLanguage != null && learnedLanguage.toLowerCase().startsWith("es")) {
            return "en";
        }
        return DEFAULT_TARGET_LANGUAGE;
    }
}
