package com.app.leelo.presentation.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import com.app.leelo.R;
import com.app.leelo.util.LanguageCatalog;
import com.app.leelo.util.OfflineMlKitTranslator;
import com.app.leelo.util.ThemeManager;
import com.app.leelo.util.TranslationPreferences;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ajustes. La seccion de significados ya no usa IA: traduccion 100% offline con ML Kit.
 * El usuario elige el idioma a aprender, descarga su paquete y gestiona los modelos descargados.
 */
public class SettingFragment extends Fragment {

    private ThemeManager themeManager;
    private TranslationPreferences translationPrefs;
    private OfflineMlKitTranslator offlineTranslator;

    private MaterialSwitch darkModeSwitch;
    private ImageView themeIcon;

    private Spinner languageSpinner;
    private MaterialButton downloadLanguageButton;
    private TextView offlineStatusText;
    private LinearLayout downloadedLanguagesContainer;

    private final List<String> languageCodes = new ArrayList<>();
    private boolean syncingSpinner = false;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_setting, container, false);

        themeManager = ThemeManager.getInstance(requireContext());
        translationPrefs = TranslationPreferences.getInstance(requireContext());
        offlineTranslator = new OfflineMlKitTranslator();

        darkModeSwitch = view.findViewById(R.id.darkModeSwitch);
        themeIcon = view.findViewById(R.id.themeIcon);
        languageSpinner = view.findViewById(R.id.languageSpinner);
        downloadLanguageButton = view.findViewById(R.id.downloadLanguageButton);
        offlineStatusText = view.findViewById(R.id.offlineStatusText);
        downloadedLanguagesContainer = view.findViewById(R.id.downloadedLanguagesContainer);

        darkModeSwitch.setChecked(themeManager.isDarkMode());
        updateIcon(themeManager.isDarkMode());
        darkModeSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            themeManager.setDarkMode(isChecked);
            updateIcon(isChecked);
        });

        setupLanguageSpinner();
        downloadLanguageButton.setOnClickListener(v -> downloadSelectedLanguage());

        refreshOfflineStatus();
        refreshDownloadedLanguages();

        return view;
    }

    private void setupLanguageSpinner() {
        languageCodes.clear();
        languageCodes.addAll(LanguageCatalog.supportedCodes());

        List<String> labels = new ArrayList<>();
        for (String code : languageCodes) {
            labels.add(LanguageCatalog.label(code));
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(), R.layout.spinner_item, labels);
        adapter.setDropDownViewResource(R.layout.spinner_item);
        syncingSpinner = true;
        languageSpinner.setAdapter(adapter);

        String saved = translationPrefs.getLearnedLanguage();
        int selectedIndex = indexOfCode(saved);
        if (selectedIndex < 0) {
            selectedIndex = indexOfCode(TranslationPreferences.DEFAULT_LEARNED_LANGUAGE);
        }
        if (selectedIndex >= 0) {
            languageSpinner.setSelection(selectedIndex);
        }
        syncingSpinner = false;

        languageSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View itemView, int position, long id) {
                if (syncingSpinner || position < 0 || position >= languageCodes.size()) {
                    return;
                }
                String code = languageCodes.get(position);
                if (!code.equalsIgnoreCase(translationPrefs.getLearnedLanguage())) {
                    translationPrefs.setLearnedLanguage(code);
                    // Si el destino choca con el origen, se recalcula al resolver.
                    refreshOfflineStatus();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private int indexOfCode(String code) {
        if (code == null) {
            return -1;
        }
        for (int i = 0; i < languageCodes.size(); i++) {
            if (languageCodes.get(i).equalsIgnoreCase(code)) {
                return i;
            }
        }
        // Prueba solo el idioma base (ej. "en-US" -> "en").
        String base = code.toLowerCase(Locale.ROOT).split("[-_]")[0];
        for (int i = 0; i < languageCodes.size(); i++) {
            if (languageCodes.get(i).equalsIgnoreCase(base)) {
                return i;
            }
        }
        return -1;
    }

    private String selectedLanguageCode() {
        int position = languageSpinner.getSelectedItemPosition();
        if (position < 0 || position >= languageCodes.size()) {
            return translationPrefs.getLearnedLanguage();
        }
        return languageCodes.get(position);
    }

    /** Descarga el paquete del idioma a aprender + el destino (~30 MB cada uno, una sola vez). */
    private void downloadSelectedLanguage() {
        String source = selectedLanguageCode();
        String target = translationPrefs.getResolvedTargetLanguage();

        translationPrefs.setLearnedLanguage(source);

        downloadLanguageButton.setEnabled(false);
        offlineStatusText.setText("Descargando modelo de " + LanguageCatalog.displayName(source) + "…");

        offlineTranslator.downloadLanguageModel(source, false, (okSource, errSource) ->
                offlineTranslator.downloadLanguageModel(target, false, (okTarget, errTarget) -> {
                    if (!isAdded()) {
                        return;
                    }
                    downloadLanguageButton.setEnabled(true);
                    if (okSource && okTarget) {
                        offlineStatusText.setText("Modelo descargado. Traducción offline lista.");
                    } else {
                        String error = !okSource ? errSource : errTarget;
                        offlineStatusText.setText("No se pudo descargar"
                                + (error == null || error.isEmpty() ? "." : ": " + error));
                    }
                    refreshOfflineStatus();
                    refreshDownloadedLanguages();
                }));
    }

    private void refreshOfflineStatus() {
        String source = translationPrefs.getLearnedLanguage();
        String target = translationPrefs.getResolvedTargetLanguage();
        offlineStatusText.setText("Aprender " + LanguageCatalog.displayName(source)
                + " · traducir a " + LanguageCatalog.displayName(target)
                + ". Paquetes ~30 MB por idioma, una sola vez.");
    }

    /** Gestor de idiomas offline: lista lo instalado y permite borrar para liberar espacio. */
    private void refreshDownloadedLanguages() {
        if (downloadedLanguagesContainer == null) {
            return;
        }
        offlineTranslator.getDownloadedLanguages(codes -> {
            if (!isAdded()) {
                return;
            }
            downloadedLanguagesContainer.removeAllViews();
            if (codes.isEmpty()) {
                TextView empty = new TextView(requireContext());
                empty.setText("No hay paquetes descargados todavía.");
                empty.setTextSize(12f);
                downloadedLanguagesContainer.addView(empty);
                return;
            }
            for (String code : codes) {
                LinearLayout row = new LinearLayout(requireContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setPadding(0, 12, 0, 12);

                TextView label = new TextView(requireContext());
                label.setText(LanguageCatalog.label(code));
                label.setTextSize(14f);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                label.setLayoutParams(labelParams);

                MaterialButton delete = new MaterialButton(requireContext());
                delete.setText("Eliminar");
                delete.setTextSize(12f);
                delete.setOnClickListener(v -> {
                    delete.setEnabled(false);
                    offlineTranslator.deleteLanguageModel(code, (ok, err) -> {
                        if (isAdded()) {
                            refreshDownloadedLanguages();
                            refreshOfflineStatus();
                        }
                    });
                });

                row.addView(label);
                row.addView(delete);
                downloadedLanguagesContainer.addView(row);
            }
        });
    }

    private void updateIcon(boolean isDark) {
        themeIcon.setImageResource(isDark ? R.drawable.ic_sun : R.drawable.ic_moon);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (offlineTranslator != null) {
            offlineTranslator.closeAll();
        }
    }
}
