package com.app.leelo.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Traduccion 100% offline con ML Kit On-Device Translation (com.google.mlkit:translate).
 *
 * <p>No envia texto a ningun servidor: la inferencia ocurre en el dispositivo con los
 * paquetes de idioma (~30 MB por idioma) descargados bajo demanda. ML Kit usa una
 * arquitectura de "pivote en ingles": cada idioma descargado traduce a/desde ingles,
 * asi que un par origen/destino necesita ambos paquetes descargados en el telefono.</p>
 *
 * <p>Version Java (sin coroutines) de la guia tecnica: envuelve {@code Task<T>} con
 * callbacks, reutiliza instancias {@link Translator} en una cache y expone gestion de
 * modelos (descargar / listar / borrar). Todos los callbacks se invocan en el hilo
 * principal porque los listeners de ML Kit corren ahi por defecto.</p>
 */
public final class OfflineMlKitTranslator {

    /** Estado del resultado de una traduccion offline. */
    public enum Status {
        SUCCESS,
        /** Faltan los paquetes de idioma en el dispositivo; hace falta descargarlos. */
        MODEL_MISSING,
        ERROR
    }

    /** Resultado de traducir. */
    public static final class TranslationResult {
        public final Status status;
        @Nullable public final String translatedText;
        @Nullable public final String error;
        @Nullable public final String sourceLang;
        @Nullable public final String targetLang;

        private TranslationResult(@NonNull Status status,
                                  @Nullable String translatedText,
                                  @Nullable String error,
                                  @Nullable String sourceLang,
                                  @Nullable String targetLang) {
            this.status = status;
            this.translatedText = translatedText;
            this.error = error;
            this.sourceLang = sourceLang;
            this.targetLang = targetLang;
        }

        public static TranslationResult success(@NonNull String translatedText) {
            return new TranslationResult(Status.SUCCESS, translatedText, null, null, null);
        }

        public static TranslationResult modelMissing(@Nullable String sourceLang, @Nullable String targetLang) {
            return new TranslationResult(Status.MODEL_MISSING, null, null, sourceLang, targetLang);
        }

        public static TranslationResult error(@Nullable String message) {
            return new TranslationResult(Status.ERROR, null, message, null, null);
        }

        public boolean isSuccess() {
            return status == Status.SUCCESS;
        }
    }

    /** Callback generico para una traduccion. Se llama en el hilo principal. */
    public interface TranslationCallback {
        void onResult(@NonNull TranslationResult result);
    }

    /** Callback de descarga/borrado de modelos. Se llama en el hilo principal. */
    public interface DownloadCallback {
        void onComplete(boolean success, @Nullable String error);
    }

    /** Callback booleano simple. */
    public interface BooleanCallback {
        void onResult(boolean value);
    }

    /** Callback con lista de codigos de idioma. */
    public interface LanguagesCallback {
        void onResult(@NonNull List<String> languageCodes);
    }

    private final RemoteModelManager modelManager = RemoteModelManager.getInstance();
    /** Cache por par de idiomas para no recrear recursos nativos C++ en cada clic. */
    private final ConcurrentHashMap<String, Translator> translatorCache = new ConcurrentHashMap<>();

    /**
     * Mapea codigos ISO / BCP-47 (es, en, fr, pt-BR, zh-CN...) a constantes oficiales de ML Kit.
     * Devuelve {@code null} si el idioma no esta soportado.
     */
    @Nullable
    public static String toMlKitLang(@Nullable String code) {
        if (code == null) {
            return null;
        }
        String trimmed = code.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        String lower = trimmed.toLowerCase(Locale.ROOT);

        // Atajos comunes (alias frecuentes).
        switch (lower) {
            case "en": case "en-us": case "en-gb": return TranslateLanguage.ENGLISH;
            case "es": case "es-es": case "es-419": return TranslateLanguage.SPANISH;
            case "fr": return TranslateLanguage.FRENCH;
            case "de": return TranslateLanguage.GERMAN;
            case "it": return TranslateLanguage.ITALIAN;
            case "pt": case "pt-br": case "pt-pt": return TranslateLanguage.PORTUGUESE;
            case "ja": return TranslateLanguage.JAPANESE;
            case "ko": return TranslateLanguage.KOREAN;
            case "zh": case "zh-cn": case "zh-hans": case "zh-tw": case "zh-hant": return TranslateLanguage.CHINESE;
            default:
                break;
        }

        // Coincidencia exacta contra la lista oficial.
        List<String> all = supportedLanguages();
        if (all.contains(lower)) {
            return lower;
        }

        // Quita la region (ej. "fr-FR" -> "fr").
        String base = lower;
        int dash = base.indexOf('-');
        int underscore = base.indexOf('_');
        int cut = -1;
        if (dash >= 0) cut = dash;
        if (underscore >= 0 && (cut < 0 || underscore < cut)) cut = underscore;
        if (cut > 0) {
            base = base.substring(0, cut);
            if (all.contains(base)) {
                return base;
            }
        }

        // Ultimo recurso: conversion oficial de etiqueta BCP-47.
        try {
            String fromTag = TranslateLanguage.fromLanguageTag(trimmed);
            if (fromTag != null) {
                return fromTag;
            }
        } catch (Exception ignored) {
            // idioma no soportado
        }
        return null;
    }

    /** Lista oficial de codigos de idioma soportados por ML Kit. */
    @NonNull
    public static List<String> supportedLanguages() {
        try {
            List<String> languages = TranslateLanguage.getAllLanguages();
            if (languages != null && !languages.isEmpty()) {
                return languages;
            }
        } catch (Exception ignored) {
            // cae al fallback
        }
        return fallbackLanguages();
    }

    /** Lista minima de idiomas ML Kit por si la API no expone getAllLanguages(). */
    @NonNull
    private static List<String> fallbackLanguages() {
        String[] codes = {
                "af", "ar", "be", "bg", "bn", "ca", "cs", "cy", "da", "de", "el", "en", "eo",
                "es", "et", "fa", "fi", "fr", "ga", "gl", "gu", "he", "hi", "hr", "ht", "hu",
                "id", "is", "it", "ja", "ka", "kn", "ko", "lt", "lv", "mk", "mr", "ms", "mt",
                "nl", "no", "pl", "pt", "ro", "ru", "sk", "sl", "sq", "sv", "sw", "ta", "te",
                "th", "tl", "tr", "uk", "ur", "vi", "zh"
        };
        List<String> list = new ArrayList<>();
        Collections.addAll(list, codes);
        return list;
    }

    /** Verifica si ambos modelos (origen y destino) ya estan descargados en el dispositivo. */
    public void areModelsReady(@NonNull String sourceCode, @NonNull String targetCode,
                               @NonNull BooleanCallback callback) {
        String src = toMlKitLang(sourceCode);
        String tgt = toMlKitLang(targetCode);
        if (src == null || tgt == null) {
            callback.onResult(false);
            return;
        }
        if (src.equals(tgt)) {
            // Mismo idioma: no hace falta traduccion ni modelo extra.
            callback.onResult(true);
            return;
        }
        isModelDownloaded(src, srcReady -> {
            if (!srcReady) {
                callback.onResult(false);
                return;
            }
            isModelDownloaded(tgt, callback::onResult);
        });
    }

    /** Verifica si el paquete de idioma ya vive en el almacenamiento privado de la app. */
    public void isModelDownloaded(@NonNull String langCode, @NonNull BooleanCallback callback) {
        String mlLang = toMlKitLang(langCode);
        if (mlLang == null) {
            callback.onResult(false);
            return;
        }
        TranslateRemoteModel model = new TranslateRemoteModel.Builder(mlLang).build();
        modelManager.isModelDownloaded(model)
                .addOnSuccessListener(downloaded -> callback.onResult(downloaded != null && downloaded))
                .addOnFailureListener(e -> callback.onResult(false));
    }

    /**
     * Descarga el paquete de idioma bajo demanda (~30 MB una sola vez).
     * No requiere API key ni cobro; necesita internet una vez.
     *
     * @param requireWifi si es true solo descarga por Wi-Fi. Por defecto el flujo de la app
     *                    pregunta y permite cualquier red activa (ver guia).
     */
    public void downloadLanguageModel(@NonNull String langCode, boolean requireWifi,
                                      @NonNull DownloadCallback callback) {
        String mlLang = toMlKitLang(langCode);
        if (mlLang == null) {
            callback.onComplete(false, "Idioma no soportado: " + langCode);
            return;
        }
        TranslateRemoteModel model = new TranslateRemoteModel.Builder(mlLang).build();
        DownloadConditions.Builder conditions = new DownloadConditions.Builder();
        if (requireWifi) {
            conditions.requireWifi();
        }
        modelManager.download(model, conditions.build())
                .addOnSuccessListener(v -> callback.onComplete(true, null))
                .addOnFailureListener(e -> callback.onComplete(false, message(e)));
    }

    /**
     * Traduce texto localmente. Si falta el modelo y {@code autoDownloadIfMissing} es true,
     * lo descarga primero; si no, informa {@link Status#MODEL_MISSING} sin bloquear la UI.
     */
    public void translateOffline(@NonNull String text,
                                 @NonNull String sourceCode,
                                 @NonNull String targetCode,
                                 boolean autoDownloadIfMissing,
                                 @NonNull TranslationCallback callback) {
        if (text.trim().isEmpty()) {
            callback.onResult(TranslationResult.error("Texto vacio"));
            return;
        }
        if (sourceCode.trim().equalsIgnoreCase(targetCode.trim())) {
            callback.onResult(TranslationResult.success(text));
            return;
        }

        String src = toMlKitLang(sourceCode);
        if (src == null) {
            callback.onResult(TranslationResult.error("Idioma origen no soportado"));
            return;
        }
        String tgt = toMlKitLang(targetCode);
        if (tgt == null) {
            callback.onResult(TranslationResult.error("Idioma destino no soportado"));
            return;
        }
        if (src.equals(tgt)) {
            callback.onResult(TranslationResult.success(text));
            return;
        }

        areModelsReady(src, tgt, ready -> {
            if (!ready && !autoDownloadIfMissing) {
                callback.onResult(TranslationResult.modelMissing(src, tgt));
                return;
            }
            Translator translator = getOrCreateTranslator(src, tgt);
            Runnable doTranslate = () -> translator.translate(text)
                    .addOnSuccessListener(translated ->
                            callback.onResult(TranslationResult.success(translated)))
                    .addOnFailureListener(e ->
                            callback.onResult(TranslationResult.error(message(e))));

            if (ready) {
                doTranslate.run();
            } else {
                // El usuario acepto auto-descarga: descarga solo lo necesario y traduce.
                translator.downloadModelIfNeeded(new DownloadConditions.Builder().build())
                        .addOnSuccessListener(v -> doTranslate.run())
                        .addOnFailureListener(e ->
                                callback.onResult(TranslationResult.error(message(e))));
            }
        });
    }

    /**
     * Atajo: traduce y, si falta el modelo, lo descarga automaticamente antes de traducir.
     * Equivale a {@code translateOffline(..., autoDownloadIfMissing = true, ...)}.
     */
    public void translateOfflineAutoDownload(@NonNull String text,
                                             @NonNull String sourceCode,
                                             @NonNull String targetCode,
                                             @NonNull TranslationCallback callback) {
        translateOffline(text, sourceCode, targetCode, true, callback);
    }

    /** Lista los codigos de idioma ya descargados en el celular (Ajustes / gestor offline). */
    public void getDownloadedLanguages(@NonNull LanguagesCallback callback) {
        modelManager.getDownloadedModels(TranslateRemoteModel.class)
                .addOnSuccessListener(models -> {
                    List<String> codes = new ArrayList<>();
                    if (models != null) {
                        for (TranslateRemoteModel model : models) {
                            codes.add(model.getLanguage());
                        }
                    }
                    callback.onResult(codes);
                })
                .addOnFailureListener(e -> callback.onResult(new ArrayList<>()));
    }

    /** Permite al usuario borrar un idioma para liberar ~30 MB de espacio. */
    public void deleteLanguageModel(@NonNull String langCode, @NonNull DownloadCallback callback) {
        String mlLang = toMlKitLang(langCode);
        if (mlLang == null) {
            callback.onComplete(false, "Idioma no soportado: " + langCode);
            return;
        }
        TranslateRemoteModel model = new TranslateRemoteModel.Builder(mlLang).build();
        modelManager.deleteDownloadedModel(model)
                .addOnSuccessListener(v -> callback.onComplete(true, null))
                .addOnFailureListener(e -> callback.onComplete(false, message(e)));
    }

    private Translator getOrCreateTranslator(@NonNull String src, @NonNull String tgt) {
        String key = src + "_" + tgt;
        Translator existing = translatorCache.get(key);
        if (existing != null) {
            return existing;
        }
        TranslatorOptions options = new TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(tgt)
                .build();
        Translator created = Translation.getClient(options);
        Translator previous = translatorCache.putIfAbsent(key, created);
        if (previous != null) {
            // Otro hilo gano la carrera: cierra el duplicado para no filtrar memoria nativa.
            created.close();
            return previous;
        }
        return created;
    }

    /** IMPORTANTE: llamar al liberar la pantalla (onDestroy) para liberar memoria nativa C++. */
    public void closeAll() {
        for (Translator translator : translatorCache.values()) {
            try {
                translator.close();
            } catch (Exception ignored) {
            }
        }
        translatorCache.clear();
    }

    @NonNull
    private static String message(@Nullable Throwable t) {
        if (t == null) {
            return "Error al traducir offline";
        }
        String msg = t.getMessage();
        return msg == null || msg.isEmpty() ? t.getClass().getSimpleName() : msg;
    }
}
