package com.app.leelo.presentation.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.app.leelo.R;
import com.app.leelo.util.LanguageCatalog;
import com.app.leelo.util.OfflineMlKitTranslator;
import com.app.leelo.util.OnboardingPreferences;
import com.app.leelo.util.ThemeManager;
import com.app.leelo.util.TranslationPreferences;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

/**
 * Primera ejecucion. Flujo: bienvenida -> leer -> elegir idioma a aprender + descargar
 * paquete offline -> anadir textos. Sin IA ni claves API.
 */
public class OnboardingActivity extends AppCompatActivity {

    private static final int[] PAGES = {
            R.layout.onboarding_page_welcome,
            R.layout.onboarding_page_read,
            R.layout.onboarding_page_language,
            R.layout.onboarding_page_add
    };

    private FrameLayout pageContainer;
    private MaterialButton nextButton;
    private TextView pageIndicator;
    private View[] dots;
    private int current = 0;
    private boolean animating = false;
    private long duration = 130L;

    private TranslationPreferences translationPrefs;
    private OfflineMlKitTranslator offlineTranslator;

    // Estado de la pagina de idioma (se rellena al inflarla).
    private List<String> languageCodes = new ArrayList<>();
    private boolean syncingSpinner = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.getInstance(this).applyTheme();
        super.onCreate(savedInstanceState);

        if (OnboardingPreferences.isDone(this)) {
            openMain();
            return;
        }

        translationPrefs = TranslationPreferences.getInstance(this);
        offlineTranslator = new OfflineMlKitTranslator();

        setContentView(R.layout.activity_onboarding);
        applySystemBarInsets(findViewById(R.id.onboardingRoot));
        duration = Settings.Global.getFloat(getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ? 0L : 130L;

        pageContainer = findViewById(R.id.pageContainer);
        nextButton = findViewById(R.id.nextButton);
        pageIndicator = findViewById(R.id.pageIndicator);
        dots = new View[]{findViewById(R.id.dot1), findViewById(R.id.dot2),
                findViewById(R.id.dot3), findViewById(R.id.dot4)};

        nextButton.setOnClickListener(v -> {
            if (current == PAGES.length - 1) {
                finishOnboarding();
            } else {
                showPage(current + 1, true);
            }
        });
        findViewById(R.id.skipButton).setOnClickListener(v -> finishOnboarding());

        showPage(0, false);
    }

    private void showPage(int index, boolean animate) {
        View page = LayoutInflater.from(this).inflate(PAGES[index], pageContainer, false);
        View oldPage = pageContainer.getChildAt(0);

        // Si es la pagina de idioma, poblar spinner + descarga.
        setupLanguagePage(page);

        if (!animate || oldPage == null || duration == 0L) {
            pageContainer.removeAllViews();
            pageContainer.addView(page);
            animateVisual(page);
            playPageAnimation(page, index, false);
            updateDots(index, false);
            updateLabel(index);
            current = index;
            return;
        }

        if (animating) {
            return;
        }
        animating = true;
        page.setAlpha(0f);
        page.setTranslationX(24f);
        pageContainer.addView(page);
        animateVisual(page);
        playPageAnimation(page, index, true);

        oldPage.animate()
                .alpha(0f)
                .translationX(-24f)
                .setDuration(duration)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        pageContainer.removeView(oldPage);
                    }
                })
                .start();

        page.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(duration)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        animating = false;
                    }
                })
                .start();

        updateDots(index, true);
        updateLabel(index);
        current = index;
    }

    /** Pagina "Elige tu idioma": selector ML Kit + descarga del paquete offline. */
    private void setupLanguagePage(View page) {
        Spinner spinner = page.findViewById(R.id.languageSpinner);
        if (spinner == null) {
            return; // no es la pagina de idioma
        }
        MaterialButton downloadButton = page.findViewById(R.id.downloadLanguageButton);
        TextView statusText = page.findViewById(R.id.downloadStatusText);

        languageCodes = LanguageCatalog.supportedCodes();
        List<String> labels = new ArrayList<>();
        for (String code : languageCodes) {
            labels.add(LanguageCatalog.label(code));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.spinner_item, labels);
        adapter.setDropDownViewResource(R.layout.spinner_item);

        syncingSpinner = true;
        spinner.setAdapter(adapter);

        String saved = translationPrefs.getLearnedLanguage();
        int selectedIndex = indexOfCode(saved);
        if (selectedIndex < 0) {
            selectedIndex = indexOfCode(TranslationPreferences.DEFAULT_LEARNED_LANGUAGE);
        }
        if (selectedIndex >= 0) {
            spinner.setSelection(selectedIndex);
        }
        syncingSpinner = false;

        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View itemView, int position, long id) {
                if (syncingSpinner || position < 0 || position >= languageCodes.size()) {
                    return;
                }
                String code = languageCodes.get(position);
                translationPrefs.setLearnedLanguage(code);
                if (statusText != null) {
                    statusText.setText("Idioma elegido: " + LanguageCatalog.displayName(code)
                            + ". Toca Descargar para tener traducción offline.");
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        if (downloadButton != null) {
            downloadButton.setOnClickListener(v -> {
                String code = spinner.getSelectedItemPosition() >= 0
                        && spinner.getSelectedItemPosition() < languageCodes.size()
                        ? languageCodes.get(spinner.getSelectedItemPosition())
                        : translationPrefs.getLearnedLanguage();
                String target = translationPrefs.getResolvedTargetLanguage();
                translationPrefs.setLearnedLanguage(code);

                downloadButton.setEnabled(false);
                if (statusText != null) {
                    statusText.setText("Descargando modelo (~30 MB)…");
                }
                offlineTranslator.downloadLanguageModel(code, false, (okSource, errSource) ->
                        offlineTranslator.downloadLanguageModel(target, false, (okTarget, errTarget) -> {
                            downloadButton.setEnabled(true);
                            if (statusText == null) {
                                return;
                            }
                            if (okSource && okTarget) {
                                statusText.setText("Modelo descargado. Traducción offline lista.");
                            } else {
                                String error = !okSource ? errSource : errTarget;
                                statusText.setText("No se pudo descargar"
                                        + (error == null || error.isEmpty() ? "." : ": " + error));
                            }
                        }));
            });
        }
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
        String base = code.toLowerCase(java.util.Locale.ROOT).split("[-_]")[0];
        for (int i = 0; i < languageCodes.size(); i++) {
            if (languageCodes.get(i).equalsIgnoreCase(base)) {
                return i;
            }
        }
        return -1;
    }

    private void animateVisual(View page) {
        View visual = page.findViewById(R.id.pageVisual);
        if (visual == null || duration == 0L) {
            return;
        }
        visual.setAlpha(0f);
        visual.setTranslationY(8f);
        visual.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(40L)
                .setDuration(duration + 20L)
                .start();
    }

    /** Small, sequenced demos: each motion is short, but together they explain the real flow. */
    private void playPageAnimation(View page, int index, boolean afterTransition) {
        if (duration == 0L) {
            return;
        }
        long base = afterTransition ? duration + 40L : 60L;

        if (index == 0) {
            revealInOrder(base, page.findViewById(R.id.welcomeEyebrow));
            revealInOrder(base + 60L, page.findViewById(R.id.pageTitle));
            revealInOrder(base + 140L, page.findViewById(R.id.pageBody));
            drawLine(page.findViewById(R.id.welcomeRule), base + 220L, duration);
            drawLine(page.findViewById(R.id.welcomeUnderline), base + 400L, duration);
            return;
        }

        revealInOrder(base, page.findViewById(R.id.pageTitle), page.findViewById(R.id.pageBody));

        if (index == 1) {
            highlightWord(page.findViewById(R.id.demoSentence), "ticket");
            revealInOrder(base + 160L, page.findViewById(R.id.demoPopup));
            revealInOrder(base + 320L, page.findViewById(R.id.demoSavedChip));
        } else if (index == PAGES.length - 1) {
            revealInOrder(base + 100L,
                    page.findViewById(R.id.addOption1),
                    page.findViewById(R.id.addOption2),
                    page.findViewById(R.id.addOption3));
        }
    }

    private void drawLine(View view, long delay, long length) {
        if (view == null) {
            return;
        }
        view.setPivotX(0f);
        view.setScaleX(0f);
        view.animate().scaleX(1f).setStartDelay(delay).setDuration(length).start();
    }

    private void revealInOrder(long delay, View... views) {
        for (View view : views) {
            if (view == null) {
                continue;
            }
            view.setAlpha(0f);
            view.setTranslationY(8f);
            view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(delay)
                    .setDuration(duration)
                    .start();
        }
    }

    private void highlightWord(TextView view, String word) {
        if (view == null) {
            return;
        }
        String text = view.getText().toString();
        int start = text.indexOf(word);
        if (start < 0) {
            return;
        }
        SpannableString spannable = new SpannableString(text);
        int end = start + word.length();
        spannable.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        spannable.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        view.setText(spannable);
    }

    private void updateDots(int index, boolean animate) {
        for (int i = 0; i < dots.length; i++) {
            View dot = dots[i];
            boolean selected = i == index;
            dot.setBackgroundResource(selected
                    ? R.drawable.onboarding_dot_selected : R.drawable.onboarding_dot);
            ViewGroup.LayoutParams params = dot.getLayoutParams();
            params.width = dp(selected ? 18 : 6);
            dot.setLayoutParams(params);
            if (animate && duration > 0L) {
                dot.setScaleX(0.8f);
                dot.animate().scaleX(1f).setDuration(duration).start();
            }
        }
    }

    private void updateLabel(int index) {
        nextButton.setText(index == PAGES.length - 1 ? "Empezar" : "Siguiente");
        if (pageIndicator != null) {
            pageIndicator.setText((index + 1) + " de " + PAGES.length);
        }
    }

    /** Suma los insets de las barras del sistema al padding original de la pantalla. */
    private void applySystemBarInsets(View root) {
        if (root == null) {
            return;
        }
        final int baseLeft = root.getPaddingLeft();
        final int baseTop = root.getPaddingTop();
        final int baseRight = root.getPaddingRight();
        final int baseBottom = root.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(
                    baseLeft + systemBars.left,
                    baseTop + systemBars.top,
                    baseRight + systemBars.right,
                    baseBottom + systemBars.bottom
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    private void finishOnboarding() {
        OnboardingPreferences.setDone(this);
        openMain();
    }

    private void openMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
        if (duration > 0L) {
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        }
    }

    @Override
    public void onBackPressed() {
        if (current > 0 && !animating) {
            showPage(current - 1, true);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (offlineTranslator != null) {
            offlineTranslator.closeAll();
        }
        super.onDestroy();
    }
}
