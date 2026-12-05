package com.app.leelo.presentation.ui;

import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.content.res.ColorStateList;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.Layout;
import android.text.TextUtils;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.RadioButton;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.collection.LruCache;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.app.leelo.R;
import com.app.leelo.domain.model.Word;
import com.app.leelo.domain.repository.TextRepository;
import com.app.leelo.domain.repository.WordRepository;
import com.app.leelo.util.ReadingPreferences;
import com.app.leelo.util.HybridBookContent;
import com.app.leelo.util.AppExecutors;
import com.app.leelo.util.TextPaginationUtils;
import com.app.leelo.util.ThemeManager;
import com.app.leelo.util.OfflineMlKitTranslator;
import com.app.leelo.util.TranslationPreferences;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.io.File;
import org.json.JSONException;
import java.util.concurrent.atomic.AtomicInteger;

public class ReadingActivity extends AppCompatActivity {

    private static final int PAGE_CONTENT_PADDING_DP = 40;
    private static final String STATE_TEXT_ONLY_MODE = "text_only_mode";
    private static final String IMAGE_PAGE_PREFIX = "\u0001pdf-image:";
    private ViewPager2 viewPager;
    private MaterialToolbar toolbar;
    private TextView pageIndicator;
    private TextView textTitle;
    private MaterialButton focusModeExitButton;
    private boolean isFocusMode = false;
    private boolean titleVisibleOnPage = false;
    private boolean useSerif = true;
    private long lastWordClickAt = 0L;
    private ThemeManager themeManager;
    private final List<String> pages = new ArrayList<>();
    private PageAdapter adapter;
    private TextRepository textRepository;
    private WordRepository wordRepository;
    private long textId;
    private String title;
    private boolean isDataLoaded = false;
    private boolean textOnlyMode = false;
    private boolean hasIllustrations = false;
    private float currentTextSize = 16f;
    private TextView previewText;
    private ReadingPreferences readingPrefs;
    private TranslationPreferences translationPrefs;
    private OfflineMlKitTranslator offlineTranslator;
    private final Map<String, Word.State> savedWordsState = new HashMap<>();
    private final Map<String, String> savedWordsMeaning = new HashMap<>();
    private int pendingWordWrites = 0;
    private String loadedContent;
    private boolean hasRestoredSavedPage = false;
    private int savedCurrentPage = 1;
    private int lastSavedPage = -1;
    private int lastSavedTotalPages = -1;
    private int lastPageWidth = -1;
    private int lastPageHeight = -1;
    private final AppExecutors executors = AppExecutors.getInstance();
    private final AtomicInteger paginationGeneration = new AtomicInteger();
    private TextToSpeech textToSpeech;
    private PopupWindow focusTranslationPopup;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reading);
        applySystemBarInsets(findViewById(R.id.readingRoot));
        if (savedInstanceState != null) {
            textOnlyMode = savedInstanceState.getBoolean(STATE_TEXT_ONLY_MODE, false);
        }

        textRepository = TextRepository.RepositoryProvider.getInstance(this);
        wordRepository = WordRepository.RepositoryProvider.getInstance(this);
        readingPrefs = ReadingPreferences.getInstance(this);
        translationPrefs = TranslationPreferences.getInstance(this);
        offlineTranslator = new OfflineMlKitTranslator();
        themeManager = ThemeManager.getInstance(this);
        isFocusMode = readingPrefs.isFocusMode();
        useSerif = readingPrefs.isSerif();
        textToSpeech = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                textToSpeech.setLanguage(Locale.US);
            }
        });
        currentTextSize = readingPrefs.getTextSize();
        textId = getIntent().getLongExtra("text_id", -1);
        title = getIntent().getStringExtra("title");

        initViews();
        setupToolbar(title);
        applyChromeVisibility();
        updateReadingModeMenuItem();

        if (textId != -1) {
            loadTextData();
        } else {
            showErrorAndFinish();
        }

        loadSavedWordsOnce();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean(STATE_TEXT_ONLY_MODE, textOnlyMode);
        super.onSaveInstanceState(outState);
    }

    private void loadSavedWordsOnce() {
        wordRepository.getAllWords().observe(this, words -> {
            if (pendingWordWrites > 0) {
                return;
            }

            savedWordsState.clear();
            savedWordsMeaning.clear();

            if (words != null) {
                for (Word word : words) {
                    String rawWord = word.getWord();
                    if (rawWord == null || rawWord.isEmpty()) {
                        continue;
                    }

                    String key = normalizeWordKey(rawWord);
                    if (key.isEmpty()) {
                        continue;
                    }

                    if (savedWordsState.containsKey(key)) {
                        continue;
                    }

                    savedWordsState.put(key, word.getState());
                    savedWordsMeaning.put(key, word.getMeaning());
                }
            }

            if (adapter != null) {
                adapter.updateWords(new HashMap<>(savedWordsState));
            }
        });
    }

    private void loadTextData() {
        textRepository.getTextById(textId).observe(this, text -> {
            if (text != null && text.content != null) {
                if (title == null) {
                    title = text.title;
                    setupToolbar(title);
                }
                savedCurrentPage = Math.max(1, text.currentPage);

                if (!text.content.equals(loadedContent)) {
                    loadedContent = text.content;
                    hasRestoredSavedPage = false;
                    processTextInChunks(text.content);
                } else if (!hasRestoredSavedPage && !pages.isEmpty()) {
                    restoreSavedPageIfNeeded();
                }
            } else {
                showErrorAndFinish();
            }
        });
    }

    private void processTextInChunks(String fullText) {
        if (viewPager.getWidth() == 0 || viewPager.getHeight() == 0) {
            viewPager.post(() -> processTextInChunks(fullText));
            return;
        }

        int horizontalPaddingPx = dpToPx(PAGE_CONTENT_PADDING_DP);
        int verticalPaddingPx = dpToPx(PAGE_CONTENT_PADDING_DP);
        int pageWidth = Math.max(1, viewPager.getWidth() - horizontalPaddingPx);
        int pageHeight = Math.max(1, viewPager.getHeight() - verticalPaddingPx);

        TextPaginationUtils.PageMetrics metrics = TextPaginationUtils.calculatePageMetrics(
                pageWidth,
                pageHeight,
                getResources().getDisplayMetrics().scaledDensity,
                getResources().getDisplayMetrics().density,
                currentTextSize,
                useSerif ? Typeface.SERIF : Typeface.SANS_SERIF
        );
        final List<HybridBookContent.Block> contentBlocks;
        try {
            contentBlocks = HybridBookContent.decode(fullText);
        } catch (JSONException e) {
            android.widget.Toast.makeText(this, "No se pudo abrir el contenido del libro", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        hasIllustrations = false;
        for (HybridBookContent.Block block : contentBlocks) {
            if (block.isImage()) {
                hasIllustrations = true;
                break;
            }
        }
        final int generation = paginationGeneration.incrementAndGet();
        final boolean onlyText = textOnlyMode;

        // StaticLayout over a complete imported book is expensive. Keep it off the UI
        // thread so swipes and the word tooltip remain responsive.
        executors.diskIO().execute(() -> {
            List<String> paginatedPages = new ArrayList<>();
            StringBuilder textRun = new StringBuilder();
            for (HybridBookContent.Block block : contentBlocks) {
                if (block.isImage()) {
                    appendPaginatedText(paginatedPages, textRun, metrics);
                    if (!onlyText) {
                        paginatedPages.add(IMAGE_PAGE_PREFIX + block.imagePath);
                    }
                } else {
                    if (textRun.length() > 0) {
                        textRun.append("\n\n");
                    }
                    textRun.append(block.text);
                }
            }
            appendPaginatedText(paginatedPages, textRun, metrics);
            runOnUiThread(() -> {
                if (generation != paginationGeneration.get() || !fullText.equals(loadedContent)) {
                    return;
                }

                pages.clear();
                pages.addAll(paginatedPages);

                if (adapter == null) {
                    adapter = new PageAdapter(
                            pages, currentTextSize, useSerif, savedWordsState, this, isFocusMode
                    );
                    viewPager.setAdapter(adapter);

                    viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
                        @Override
                        public void onPageSelected(int position) {
                            updatePageIndicator(position);
                            updateReadingTitleLayout(position == 0);
                            persistReadingProgress(position);
                        }
                    });
                } else {
                    adapter.refreshContent(currentTextSize, useSerif);
                }

                restoreSavedPageIfNeeded();
                isDataLoaded = true;
            });
        });
    }

    private void appendPaginatedText(
            List<String> pages,
            StringBuilder textRun,
            TextPaginationUtils.PageMetrics metrics
    ) {
        if (textRun.length() > 0) {
            pages.addAll(TextPaginationUtils.paginateText(textRun.toString(), metrics));
            textRun.setLength(0);
        }
    }

    private void showImageDialog(String imagePath) {
        File imageFile = new File(getFilesDir(), imagePath);
        if (!imageFile.isFile()) {
            android.widget.Toast.makeText(this, "No se encontró la ilustración", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }

        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        ImageView imageView = new ImageView(this);
        imageView.setBackgroundColor(android.graphics.Color.BLACK);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageView.setImageBitmap(decodeImage(imageFile));
        imageView.setOnClickListener(view -> dialog.dismiss());
        dialog.setContentView(imageView);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            dialog.getWindow().setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            );
        }
    }

    private android.graphics.Bitmap decodeImage(File imageFile) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(imageFile.getAbsolutePath(), options);
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize > 1600
                || options.outHeight / options.inSampleSize > 2000) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(imageFile.getAbsolutePath(), options);
    }

    private void restoreSavedPageIfNeeded() {
        if (pages.isEmpty()) {
            updatePageIndicator(0);
            return;
        }

        int restoredPosition = Math.max(0, Math.min(savedCurrentPage - 1, pages.size() - 1));
        hasRestoredSavedPage = true;
        viewPager.setCurrentItem(restoredPosition, false);
        updatePageIndicator(restoredPosition);
        updateReadingTitleLayout(restoredPosition == 0);
        persistReadingProgress(restoredPosition);
    }

    private void updateReadingTitleLayout(boolean showTitle) {
        titleVisibleOnPage = showTitle;

        ConstraintLayout.LayoutParams params =
                (ConstraintLayout.LayoutParams) viewPager.getLayoutParams();
        if (showTitle) {
            params.topToTop = ConstraintLayout.LayoutParams.UNSET;
            params.topToBottom = R.id.textTitle;
            params.topMargin = dpToPx(12);
        } else {
            params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID;
            params.topToBottom = ConstraintLayout.LayoutParams.UNSET;
            params.topMargin = 0;
        }
        viewPager.setLayoutParams(params);
        applyChromeVisibility();
    }

    private void updatePageIndicator(int position) {
        int currentPage = position + 1;
        int totalPages = pages.size();

        if (pageIndicator != null) {
            pageIndicator.setText(getString(R.string.page_indicator, currentPage, totalPages));
        }
    }

    /** A centered page tap also toggles focus mode when it is not selecting a word. */
    private void handleReaderTap(float x, float y, View source) {
        if (System.currentTimeMillis() - lastWordClickAt < 500L) {
            return;
        }

        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        boolean inCenter = x > width * 0.25f && x < width * 0.75f
                && y > height * 0.25f && y < height * 0.75f;
        if (!inCenter) {
            return;
        }

        source.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        setFocusMode(!isFocusMode);
    }

    private void setFocusMode(boolean enabled) {
        if (isFocusMode == enabled) {
            return;
        }
        isFocusMode = enabled;
        readingPrefs.setFocusMode(enabled);
        updateReadingModeMenuItem();
        if (adapter != null) {
            adapter.setFocusMode(enabled);
        }
        if (focusTranslationPopup != null) {
            focusTranslationPopup.dismiss();
            focusTranslationPopup = null;
        }

        int duration = shouldReduceMotion() ? 0 : 120;
        fadeView(toolbar, !enabled, duration);
        fadeView(pageIndicator, !enabled, duration);
        fadeView(focusModeExitButton, enabled, duration);
        if (titleVisibleOnPage) {
            fadeView(textTitle, !enabled, duration);
        }
    }

    private void applyChromeVisibility() {
        boolean show = !isFocusMode;
        setViewVisibility(toolbar, show);
        setViewVisibility(pageIndicator, show);
        setViewVisibility(textTitle, show && titleVisibleOnPage);
        setViewVisibility(focusModeExitButton, isFocusMode);
    }

    private void setViewVisibility(View view, boolean visible) {
        if (view != null) {
            view.animate().cancel();
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
            view.setAlpha(1f);
        }
    }

    private void fadeView(View view, boolean visible, int duration) {
        if (view == null) {
            return;
        }
        view.animate().cancel();
        if (duration == 0) {
            setViewVisibility(view, visible);
            return;
        }
        if (visible) {
            view.setAlpha(0f);
            view.setVisibility(View.VISIBLE);
            view.animate().alpha(1f).setDuration(duration).start();
        } else {
            view.animate().alpha(0f).setDuration(duration)
                    .withEndAction(() -> view.setVisibility(View.GONE)).start();
        }
    }

    private boolean shouldReduceMotion() {
        return Settings.Global.getFloat(getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
    }

    private void persistReadingProgress(int position) {
        int currentPage = position + 1;
        int totalPages = pages.size();

        if (textId == -1 || totalPages <= 0) {
            return;
        }

        if (currentPage == lastSavedPage && totalPages == lastSavedTotalPages) {
            return;
        }

        lastSavedPage = currentPage;
        lastSavedTotalPages = totalPages;
        textRepository.updateReadingProgress(textId, currentPage, totalPages, (success, id) -> {
        });
    }


    private void showErrorAndFinish() {
        finish();
    }

    private void initViews() {
        viewPager = findViewById(R.id.viewPager);
        // Keep only the adjacent page alive; each page contains many clickable spans.
        viewPager.setOffscreenPageLimit(1);
        viewPager.addOnLayoutChangeListener((view, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left;
            int height = bottom - top;
            if (width <= 0 || height <= 0 || (width == lastPageWidth && height == lastPageHeight)) {
                return;
            }
            lastPageWidth = width;
            lastPageHeight = height;
            if (loadedContent != null && isDataLoaded) {
                savedCurrentPage = viewPager.getCurrentItem() + 1;
                hasRestoredSavedPage = false;
                processTextInChunks(loadedContent);
            }
        });
        toolbar = findViewById(R.id.toolbar);
        pageIndicator = findViewById(R.id.pageIndicator);
        textTitle = findViewById(R.id.textTitle);
        focusModeExitButton = findViewById(R.id.focusModeExitButton);
        focusModeExitButton.setOnClickListener(v -> setFocusMode(false));
    }

    private void setupToolbar(String title) {
        if (toolbar.getMenu().size() == 0) {
            toolbar.inflateMenu(R.menu.reading_menu);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_settings) {
                showReadingSettingsDialog();
                return true;
            }
            if (item.getItemId() == R.id.action_reading_mode) {
                setFocusMode(!isFocusMode);
                return true;
            }
            return false;
        });
        updateReadingModeMenuItem();

        if (textTitle != null && title != null) {
            textTitle.setText(title);
        }
    }

    private void updateReadingModeMenuItem() {
        if (toolbar == null) {
            return;
        }
        android.view.MenuItem modeItem = toolbar.getMenu().findItem(R.id.action_reading_mode);
        if (modeItem != null) {
            modeItem.setTitle(isFocusMode ? "Extenso" : "Enfoque");
            modeItem.setIcon(isFocusMode
                    ? R.drawable.ic_focus_mode_exit
                    : R.drawable.ic_focus_mode);
            modeItem.setContentDescription(isFocusMode
                    ? "Cambiar al modo extenso"
                    : "Cambiar al modo enfoque");
        }
    }

    private void showReadingSettingsDialog() {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_reading_settings, null);

        Slider fontSizeSlider = dialogView.findViewById(R.id.fontSizeSlider);
        previewText = dialogView.findViewById(R.id.previewText);
        MaterialButton fontSerif = dialogView.findViewById(R.id.buttonFontSerif);
        MaterialButton fontSans = dialogView.findViewById(R.id.buttonFontSans);
        MaterialButton themeLight = dialogView.findViewById(R.id.buttonThemeLight);
        MaterialButton themeDark = dialogView.findViewById(R.id.buttonThemeDark);
        View readingModeSection = dialogView.findViewById(R.id.readingModeSection);
        SwitchMaterial illustrationsSwitch = dialogView.findViewById(R.id.switchIllustrations);

        final float[] pendingTextSize = {currentTextSize};
        final boolean[] pendingSerif = {useSerif};
        final boolean[] pendingDark = {themeManager.isDarkMode()};
        final boolean[] pendingIllustrations = {!textOnlyMode};

        fontSizeSlider.setValue(pendingTextSize[0]);
        updatePreview(previewText, pendingTextSize[0], pendingSerif[0]);
        markSelection(fontSerif, fontSans, pendingSerif[0]);
        markSelection(themeLight, themeDark, !pendingDark[0]);
        readingModeSection.setVisibility(hasIllustrations ? View.VISIBLE : View.GONE);
        illustrationsSwitch.setChecked(pendingIllustrations[0]);
        illustrationsSwitch.setOnCheckedChangeListener((button, checked) ->
                pendingIllustrations[0] = checked);

        fontSizeSlider.addOnChangeListener((slider, value, fromUser) -> {
            pendingTextSize[0] = value;
            previewText.setTextSize(TypedValue.COMPLEX_UNIT_SP, value);
        });
        fontSerif.setOnClickListener(v -> {
            pendingSerif[0] = true;
            markSelection(fontSerif, fontSans, true);
            updatePreview(previewText, pendingTextSize[0], true);
        });
        fontSans.setOnClickListener(v -> {
            pendingSerif[0] = false;
            markSelection(fontSerif, fontSans, false);
            updatePreview(previewText, pendingTextSize[0], false);
        });
        themeLight.setOnClickListener(v -> {
            pendingDark[0] = false;
            markSelection(themeLight, themeDark, true);
        });
        themeDark.setOnClickListener(v -> {
            pendingDark[0] = true;
            markSelection(themeLight, themeDark, false);
        });

        new MaterialAlertDialogBuilder(this)
                .setTitle("Ajustes de lectura")
                .setView(dialogView)
                .setPositiveButton("Aplicar", (dialog, which) ->
                        applyReadingPreferences(
                                pendingTextSize[0],
                                pendingSerif[0],
                                pendingDark[0],
                                pendingIllustrations[0]
                        ))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void updatePreview(TextView preview, float textSize, boolean serif) {
        if (preview == null) {
            return;
        }
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
        preview.setTypeface(serif ? Typeface.SERIF : Typeface.SANS_SERIF);
    }

    private void markSelection(MaterialButton first, MaterialButton second, boolean selectFirst) {
        MaterialButton selected = selectFirst ? first : second;
        MaterialButton other = selectFirst ? second : first;
        int accent = resolveThemeColor(androidx.appcompat.R.attr.colorPrimary);
        int outline = resolveThemeColor(com.google.android.material.R.attr.colorOutline);
        int onSurface = resolveThemeColor(com.google.android.material.R.attr.colorOnSurface);

        selected.setStrokeColor(ColorStateList.valueOf(accent));
        selected.setTextColor(accent);
        other.setStrokeColor(ColorStateList.valueOf(outline));
        other.setTextColor(onSurface);
    }

    private void applyReadingPreferences(float textSize, boolean serif, boolean dark, boolean showIllustrations) {
        currentTextSize = textSize;
        useSerif = serif;
        boolean newTextOnlyMode = !showIllustrations;
        boolean modeChanged = textOnlyMode != newTextOnlyMode;
        if (modeChanged && viewPager != null) {
            savedCurrentPage = viewPager.getCurrentItem() + 1;
        }
        textOnlyMode = newTextOnlyMode;
        readingPrefs.setTextSize(textSize);
        readingPrefs.setSerif(serif);

        boolean themeChanged = themeManager.isDarkMode() != dark;
        if (themeChanged) {
            themeManager.setDarkMode(dark);
            recreate();
            return;
        }

        if (loadedContent != null) {
            hasRestoredSavedPage = false;
            processTextInChunks(loadedContent);
        } else if (adapter != null) {
            adapter.refreshContent(currentTextSize, useSerif);
        }
    }

    public void showWordDialog(String selectedWord, View anchorView) {
        showWordDialog(selectedWord, anchorView, null);
    }

    private void showWordDialog(String selectedWord, View anchorView, android.text.style.ClickableSpan clickedSpan) {
        if (isFocusMode) {
            int[] anchorLocation = getWordAnchor(anchorView, clickedSpan);
            showFocusTranslationPopup(
                    selectedWord,
                    anchorLocation[0],
                    anchorLocation[1],
                    anchorLocation[2],
                    anchorLocation[3]
            );
            return;
        }

        String wordKey = normalizeWordKey(selectedWord);
        Word.State currentState = savedWordsState.get(wordKey);
        String currentMeaning = savedWordsMeaning.get(wordKey);
        boolean wordExists = currentState != null || !parseMeanings(currentMeaning).isEmpty();

        int[] anchorLocation = getWordAnchor(anchorView, clickedSpan);
        showWordPreviewPopup(
                selectedWord,
                wordKey,
                currentMeaning,
                currentState,
                wordExists,
                anchorLocation[0],
                anchorLocation[1],
                anchorLocation[2],
                anchorLocation[3]
        );
    }

    private void showFocusTranslationPopup(
            String word,
            int anchorX,
            int anchorY,
            int anchorWidth,
            int anchorHeight
    ) {
        if (focusTranslationPopup != null) {
            focusTranslationPopup.dismiss();
        }

        View popupView = LayoutInflater.from(this).inflate(R.layout.popup_focus_translation, null);
        TextView wordText = popupView.findViewById(R.id.focusTranslationWord);
        TextView translationText = popupView.findViewById(R.id.focusTranslationText);
        MaterialButton downloadButton = popupView.findViewById(R.id.focusTranslationDownload);
        wordText.setText(word);
        translationText.setText("Traduciendo…");
        downloadButton.setVisibility(View.GONE);

        Rect visibleFrame = new Rect();
        getWindow().getDecorView().getWindowVisibleDisplayFrame(visibleFrame);
        int popupWidth = Math.min(
                dpToPx(260),
                Math.max(1, visibleFrame.width() - dpToPx(32))
        );
        PopupWindow popupWindow = new PopupWindow(
                popupView,
                popupWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true
        );
        popupWindow.setElevation(dpToPx(4));
        popupWindow.setOutsideTouchable(true);
        popupWindow.setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        );
        focusTranslationPopup = popupWindow;
        popupWindow.setOnDismissListener(() -> {
            if (focusTranslationPopup == popupWindow) {
                focusTranslationPopup = null;
            }
        });

        int[] popupPosition = getFocusTranslationPopupPosition(
                popupView, popupWidth, anchorX, anchorY, anchorWidth, anchorHeight
        );
        popupWindow.showAtLocation(
                getWindow().getDecorView(),
                Gravity.TOP | Gravity.START,
                popupPosition[0],
                popupPosition[1]
        );

        String sourceLang = translationPrefs.getLearnedLanguage();
        String targetLang = translationPrefs.getResolvedTargetLanguage();

        // Modo enfoque: traduccion offline con ML Kit. Funciona sin internet una vez descargado el modelo.
        requestFocusOfflineTranslation(
                popupWindow, popupView, translationText, downloadButton,
                word, sourceLang, targetLang, popupWidth, anchorX, anchorY, anchorWidth, anchorHeight
        );

        downloadButton.setOnClickListener(v -> {
            downloadButton.setEnabled(false);
            translationText.setText("Descargando modelo…");
            downloadFocusModels(sourceLang, targetLang, () -> {
                if (!popupWindow.isShowing()) {
                    return;
                }
                downloadButton.setVisibility(View.GONE);
                downloadButton.setEnabled(true);
                requestFocusOfflineTranslation(
                        popupWindow, popupView, translationText, downloadButton,
                        word, sourceLang, targetLang, popupWidth, anchorX, anchorY, anchorWidth, anchorHeight
                );
            }, () -> {
                if (!popupWindow.isShowing()) {
                    return;
                }
                translationText.setText("No se pudo descargar el modelo.");
                downloadButton.setVisibility(View.VISIBLE);
                downloadButton.setEnabled(true);
            });
        });
    }

    private interface SimpleCallback {
        void run();
    }

    private void downloadFocusModels(String sourceLang, String targetLang,
                                     SimpleCallback onSuccess, SimpleCallback onError) {
        offlineTranslator.downloadLanguageModel(sourceLang, false, (okSource, errSource) ->
                offlineTranslator.downloadLanguageModel(targetLang, false, (okTarget, errTarget) -> {
                    if (okSource && okTarget) {
                        onSuccess.run();
                    } else {
                        onError.run();
                    }
                }));
    }

    private void requestFocusOfflineTranslation(
            PopupWindow popupWindow,
            View popupView,
            TextView translationText,
            MaterialButton downloadButton,
            String word,
            String sourceLang,
            String targetLang,
            int popupWidth,
            int anchorX,
            int anchorY,
            int anchorWidth,
            int anchorHeight
    ) {
        offlineTranslator.translateOffline(word, sourceLang, targetLang, false, result -> {
            if (!popupWindow.isShowing()) {
                return;
            }
            switch (result.status) {
                case SUCCESS: {
                    String translation = result.translatedText == null ? "" : result.translatedText.trim();
                    translationText.setText(translation.isEmpty()
                            ? "No se encontró una traducción."
                            : translation);
                    downloadButton.setVisibility(View.GONE);
                    break;
                }
                case MODEL_MISSING:
                    translationText.setText("Modelo offline no descargado.");
                    downloadButton.setVisibility(View.VISIBLE);
                    downloadButton.setEnabled(true);
                    break;
                case ERROR:
                default:
                    translationText.setText("No se encontró una traducción.");
                    downloadButton.setVisibility(View.GONE);
                    break;
            }
            popupView.post(() -> {
                if (!popupWindow.isShowing()) {
                    return;
                }
                int[] updatedPosition = getFocusTranslationPopupPosition(
                        popupView, popupWidth, anchorX, anchorY, anchorWidth, anchorHeight
                );
                popupWindow.update(
                        updatedPosition[0],
                        updatedPosition[1],
                        popupWidth,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                );
            });
        });
    }

    private int[] getFocusTranslationPopupPosition(
            View popupView,
            int popupWidth,
            int anchorX,
            int anchorY,
            int anchorWidth,
            int anchorHeight
    ) {
        View rootView = getWindow().getDecorView();
        Rect visibleFrame = new Rect();
        rootView.getWindowVisibleDisplayFrame(visibleFrame);
        popupView.measure(
                View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        );

        int screenMargin = dpToPx(12);
        int popupHeight = popupView.getMeasuredHeight();
        int localAnchorX = anchorX - visibleFrame.left;
        int localAnchorY = anchorY - visibleFrame.top;
        int x = localAnchorX + (anchorWidth - popupWidth) / 2;
        x = Math.max(screenMargin, Math.min(
                x,
                visibleFrame.width() - popupWidth - screenMargin
        ));

        int aboveY = localAnchorY - popupHeight - dpToPx(8);
        int belowY = localAnchorY + anchorHeight + dpToPx(8);
        int maxY = Math.max(screenMargin, visibleFrame.height() - popupHeight - screenMargin);
        int y = aboveY >= screenMargin ? aboveY : belowY;
        y = Math.max(screenMargin, Math.min(y, maxY));

        return new int[]{x + visibleFrame.left, y + visibleFrame.top};
    }

    private int[] getWordAnchor(View view, android.text.style.ClickableSpan clickedSpan) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        int width = view.getWidth();
        int height = view.getHeight();

        if (clickedSpan instanceof PageAdapter.WordClickableSpan && view instanceof TextView) {
            TextView textView = (TextView) view;
            android.text.Layout layout = textView.getLayout();
            android.text.Spannable text = (android.text.Spannable) textView.getText();
            int start = text.getSpanStart(clickedSpan);
            int end = text.getSpanEnd(clickedSpan);
            if (layout != null && start >= 0 && end > start) {
                int line = layout.getLineForOffset(start);
                int left = Math.round(Math.min(layout.getPrimaryHorizontal(start), layout.getPrimaryHorizontal(end)));
                int right = Math.round(Math.max(layout.getPrimaryHorizontal(start), layout.getPrimaryHorizontal(end)));
                location[0] += left;
                location[1] += layout.getLineTop(line);
                width = Math.max(1, right - left);
                height = layout.getLineBottom(line) - layout.getLineTop(line);
            }
        }
        return new int[]{location[0], location[1], width, height};
    }

    private void showWordPreviewPopup(
            String selectedWord,
            String wordKey,
            String currentMeaning,
            Word.State currentState,
            boolean wordExists,
            int anchorX,
            int anchorY,
            int anchorWidth,
            int anchorHeight
    ) {
        View popupView = LayoutInflater.from(this).inflate(R.layout.popup_word_preview, null);
        TextView previewWordText = popupView.findViewById(R.id.previewWordText);
        TextView previewEmptyText = popupView.findViewById(R.id.previewEmptyText);
        LinearLayout previewMeaningsContainer = popupView.findViewById(R.id.previewMeaningsContainer);
        LinearLayout wordStateActions = popupView.findViewById(R.id.wordStateActions);
        MaterialButton actionRemove = popupView.findViewById(R.id.actionRemove);
        MaterialButton actionQuickAdd = popupView.findViewById(R.id.actionQuickAdd);
        MaterialButton actionSpeak = popupView.findViewById(R.id.actionSpeak);
        MaterialButton actionLearning = popupView.findViewById(R.id.actionLearning);
        MaterialButton actionLearned = popupView.findViewById(R.id.actionLearned);
        MaterialButton actionIgnored = popupView.findViewById(R.id.actionIgnored);
        MaterialButton previewActionButton = popupView.findViewById(R.id.previewActionButton);
        TextView previewDictionaryLink = popupView.findViewById(R.id.previewDictionaryLink);
        MaterialButton previewDownloadButton = popupView.findViewById(R.id.previewDownloadButton);

        PopupWindow popupWindow = new PopupWindow(
                popupView,
                Math.min(dpToPx(320), getResources().getDisplayMetrics().widthPixels - dpToPx(32)),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true
        );
        popupWindow.setElevation(0f);
        popupWindow.setOutsideTouchable(true);
        popupWindow.setFocusable(true);
        popupWindow.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));

        previewWordText.setText(selectedWord);
        previewDictionaryLink.setVisibility(View.VISIBLE);
        previewDownloadButton.setVisibility(View.GONE);

        List<String> meanings = parseMeanings(currentMeaning);
        List<String> resolvedMeanings = new ArrayList<>(meanings);
        boolean hasSavedMeaning = wordExists && !meanings.isEmpty();
        if (hasSavedMeaning) {
            previewEmptyText.setVisibility(View.GONE);
            previewMeaningsContainer.setVisibility(View.VISIBLE);
            bindMeaningsPreview(previewMeaningsContainer, meanings);
            previewActionButton.setText("Editar");
        } else {
            previewEmptyText.setVisibility(View.VISIBLE);
            previewMeaningsContainer.setVisibility(View.GONE);
            previewActionButton.setText("Agregar significado");
            previewEmptyText.setText("Buscando traducción offline…");
        }

        actionQuickAdd.setVisibility(wordExists ? View.GONE : View.VISIBLE);
        wordStateActions.setVisibility(wordExists ? View.VISIBLE : View.GONE);
        actionRemove.setVisibility(wordExists ? View.VISIBLE : View.GONE);
        if (!wordExists) {
            LinearLayout.LayoutParams learningParams =
                    (LinearLayout.LayoutParams) actionLearning.getLayoutParams();
            learningParams.setMarginStart(0);
            actionLearning.setLayoutParams(learningParams);
        }
        actionSpeak.setOnClickListener(v -> speakWord(selectedWord));
        actionQuickAdd.setOnClickListener(v -> {
            saveWordToDatabase(wordKey, TextUtils.join("\n", resolvedMeanings), Word.State.NEW);
            popupWindow.dismiss();
        });

        actionRemove.setOnClickListener(v -> {
            deleteWordFromDatabase(wordKey);
            popupWindow.dismiss();
        });

        actionLearning.setOnClickListener(v -> {
            markButtonSelected(actionLearning, R.color.accent);
            markButtonDeselected(actionRemove);
            markButtonDeselected(actionLearned);
            markButtonDeselected(actionIgnored);
            saveWordToDatabase(wordKey, TextUtils.join("\n", resolvedMeanings), Word.State.LEARNING);
            popupWindow.dismiss();
        });

        actionLearned.setOnClickListener(v -> {
            markButtonSelected(actionLearned, R.color.state_learned);
            markButtonDeselected(actionRemove);
            markButtonDeselected(actionLearning);
            markButtonDeselected(actionIgnored);
            saveWordToDatabase(wordKey, TextUtils.join("\n", resolvedMeanings), Word.State.LEARNED);
            popupWindow.dismiss();
        });

        actionIgnored.setOnClickListener(v -> {
            markButtonSelected(actionIgnored, R.color.ink_muted);
            markButtonDeselected(actionRemove);
            markButtonDeselected(actionLearning);
            markButtonDeselected(actionLearned);
            saveWordToDatabase(wordKey, TextUtils.join("\n", resolvedMeanings), Word.State.IGNORED);
            popupWindow.dismiss();
        });

        if (currentState == Word.State.LEARNING) {
            markButtonSelected(actionLearning, R.color.accent);
        } else if (currentState == Word.State.LEARNED) {
            markButtonSelected(actionLearned, R.color.state_learned);
        } else if (currentState == Word.State.IGNORED) {
            markButtonSelected(actionIgnored, R.color.ink_muted);
        }

        previewActionButton.setOnClickListener(v -> {
            popupWindow.dismiss();
            Word.State latestState = savedWordsState.get(wordKey);
            String latestMeaning = savedWordsMeaning.get(wordKey);
            if ((latestMeaning == null || latestMeaning.trim().isEmpty()) && !resolvedMeanings.isEmpty()) {
                latestMeaning = TextUtils.join("\n", resolvedMeanings);
            }
            boolean isWordSaved = savedWordsState.containsKey(wordKey)
                    || !parseMeanings(savedWordsMeaning.get(wordKey)).isEmpty();
            showWordEditorSheet(selectedWord, wordKey, latestMeaning, latestState, isWordSaved);
        });

        previewDictionaryLink.setOnClickListener(v -> {
            popupWindow.dismiss();
            openDictionary(selectedWord);
        });

        popupView.measure(
                View.MeasureSpec.makeMeasureSpec(popupWindow.getWidth(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        );
        View rootView = getWindow().getDecorView();
        Rect visibleFrame = new Rect();
        rootView.getWindowVisibleDisplayFrame(visibleFrame);
        int screenWidth = visibleFrame.width();
        int screenHeight = visibleFrame.height();
        int popupWidth = popupWindow.getWidth();
        int popupHeight = popupView.getMeasuredHeight();
        int screenMargin = dpToPx(16);

        int localAnchorX = anchorX - visibleFrame.left;
        int localAnchorY = anchorY - visibleFrame.top;
        int x = localAnchorX + (anchorWidth - popupWidth) / 2;
        x = Math.max(screenMargin, Math.min(x, screenWidth - popupWidth - screenMargin));

        int preferredAboveY = localAnchorY - popupHeight - dpToPx(12);
        int fallbackBelowY = localAnchorY + anchorHeight + dpToPx(12);
        int maxY = Math.max(screenMargin, screenHeight - popupHeight - screenMargin);
        int y = preferredAboveY >= screenMargin ? preferredAboveY : fallbackBelowY;
        y = Math.max(screenMargin, Math.min(y, maxY));
        int popupScreenX = x + visibleFrame.left;

        popupWindow.showAtLocation(rootView, Gravity.TOP | Gravity.START,
                popupScreenX, y + visibleFrame.top);

        if (!hasSavedMeaning) {
            String sourceLang = translationPrefs.getLearnedLanguage();
            String targetLang = translationPrefs.getResolvedTargetLanguage();

            // Modo extenso (no enfoque): traduccion offline con ML Kit.
            requestPreviewOfflineTranslation(
                    popupWindow, popupView, previewEmptyText, previewMeaningsContainer,
                    previewDownloadButton, actionQuickAdd, wordStateActions, resolvedMeanings,
                    selectedWord, sourceLang, targetLang, popupWidth, localAnchorY, anchorHeight,
                    screenMargin, screenHeight, popupScreenX, visibleFrame.top
            );

            previewDownloadButton.setOnClickListener(v -> {
                previewDownloadButton.setEnabled(false);
                previewEmptyText.setText("Descargando modelo…");
                previewEmptyText.setVisibility(View.VISIBLE);
                downloadOfflineModels(sourceLang, targetLang, () -> {
                    if (!popupWindow.isShowing()) {
                        return;
                    }
                    previewDownloadButton.setVisibility(View.GONE);
                    previewDownloadButton.setEnabled(true);
                    requestPreviewOfflineTranslation(
                            popupWindow, popupView, previewEmptyText, previewMeaningsContainer,
                            previewDownloadButton, actionQuickAdd, wordStateActions, resolvedMeanings,
                            selectedWord, sourceLang, targetLang, popupWidth, localAnchorY, anchorHeight,
                            screenMargin, screenHeight, popupScreenX, visibleFrame.top
                    );
                }, () -> {
                    if (!popupWindow.isShowing()) {
                        return;
                    }
                    previewEmptyText.setText("No se pudo descargar el modelo.");
                    previewEmptyText.setVisibility(View.VISIBLE);
                    previewDownloadButton.setVisibility(View.VISIBLE);
                    previewDownloadButton.setEnabled(true);
                });
            });
        }
    }

    private void downloadOfflineModels(String sourceLang, String targetLang,
                                      SimpleCallback onSuccess, SimpleCallback onError) {
        offlineTranslator.downloadLanguageModel(sourceLang, false, (okSource, errSource) ->
                offlineTranslator.downloadLanguageModel(targetLang, false, (okTarget, errTarget) -> {
                    if (okSource && okTarget) {
                        onSuccess.run();
                    } else {
                        onError.run();
                    }
                }));
    }

    private void requestPreviewOfflineTranslation(
            PopupWindow popupWindow,
            View popupView,
            TextView previewEmptyText,
            LinearLayout previewMeaningsContainer,
            MaterialButton previewDownloadButton,
            MaterialButton actionQuickAdd,
            LinearLayout wordStateActions,
            List<String> resolvedMeanings,
            String selectedWord,
            String sourceLang,
            String targetLang,
            int popupWidth,
            int localAnchorY,
            int anchorHeight,
            int screenMargin,
            int screenHeight,
            int popupScreenX,
            int visibleFrameTop
    ) {
        offlineTranslator.translateOffline(selectedWord, sourceLang, targetLang, false, result -> {
            if (!popupWindow.isShowing()) {
                return;
            }
            if (result.status == OfflineMlKitTranslator.Status.MODEL_MISSING) {
                // Modelo offline no descargado: ofrecer boton claro "Descargar (~30 MB)".
                previewEmptyText.setText("Modelo offline no descargado.");
                previewEmptyText.setVisibility(View.VISIBLE);
                previewMeaningsContainer.setVisibility(View.GONE);
                previewDownloadButton.setText("Descargar paquete offline (~30 MB)");
                previewDownloadButton.setVisibility(View.VISIBLE);
                previewDownloadButton.setEnabled(true);
            } else if (result.isSuccess()) {
                String translation = result.translatedText == null ? "" : result.translatedText.trim();
                if (translation.isEmpty()) {
                    previewEmptyText.setText("No se encontró una traducción. Puedes agregar el significado.");
                    previewEmptyText.setVisibility(View.VISIBLE);
                    previewMeaningsContainer.setVisibility(View.GONE);
                } else {
                    // Traduccion offline instantanea + la guardas si quieres.
                    resolvedMeanings.clear();
                    resolvedMeanings.add(translation);
                    previewEmptyText.setVisibility(View.GONE);
                    previewMeaningsContainer.setVisibility(View.VISIBLE);
                    bindMeaningsPreview(previewMeaningsContainer, resolvedMeanings);
                    actionQuickAdd.setVisibility(View.GONE);
                    wordStateActions.setVisibility(View.VISIBLE);
                }
                previewDownloadButton.setVisibility(View.GONE);
            } else {
                previewEmptyText.setText("No se pudo traducir offline. Puedes agregar el significado.");
                previewEmptyText.setVisibility(View.VISIBLE);
                previewMeaningsContainer.setVisibility(View.GONE);
                previewDownloadButton.setVisibility(View.GONE);
            }
            popupView.post(() -> {
                if (!popupWindow.isShowing()) {
                    return;
                }
                popupView.measure(
                        View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                );
                int expandedHeight = popupView.getMeasuredHeight();
                int expandedAboveY = localAnchorY - expandedHeight - dpToPx(12);
                int expandedBelowY = localAnchorY + anchorHeight + dpToPx(12);
                int expandedMaxY = Math.max(screenMargin, screenHeight - expandedHeight - screenMargin);
                int expandedY = expandedAboveY >= screenMargin ? expandedAboveY : expandedBelowY;
                expandedY = Math.max(screenMargin, Math.min(expandedY, expandedMaxY));
                popupWindow.update(popupScreenX, expandedY + visibleFrameTop, popupWidth,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
            });
        });
    }

    private void showWordEditorSheet(
            String selectedWord,
            String wordKey,
            String currentMeaning,
            Word.State currentState,
            boolean wordExists
    ) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.sheet_word_editor, null);

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(dialogView);

        TextView selectedWordText = dialogView.findViewById(R.id.editorWordText);
        LinearLayout meaningInputsContainer = dialogView.findViewById(R.id.meaningInputsContainer);
        MaterialButton addMeaningButton = dialogView.findViewById(R.id.addMeaningButton);
        MaterialButton saveWordButton = dialogView.findViewById(R.id.saveWordButton);
        MaterialButton deleteWordButton = dialogView.findViewById(R.id.deleteWordButton);
        RadioButton radioLearning = dialogView.findViewById(R.id.radioLearning);
        RadioButton radioLearned = dialogView.findViewById(R.id.radioLearned);
        RadioButton radioIgnored = dialogView.findViewById(R.id.radioIgnored);

        selectedWordText.setText(selectedWord);

        List<String> meanings = parseMeanings(currentMeaning);
        if (meanings.isEmpty()) {
            addMeaningInput(meaningInputsContainer, "");
        } else {
            for (String meaning : meanings) {
                addMeaningInput(meaningInputsContainer, meaning);
            }
        }

        addMeaningButton.setOnClickListener(v -> addMeaningInput(meaningInputsContainer, ""));

        if (currentState == Word.State.LEARNED) {
            radioLearned.setChecked(true);
        } else if (currentState == Word.State.IGNORED) {
            radioIgnored.setChecked(true);
        } else {
            // LEARNING, NEW and words not saved yet default to "Aprendiendo".
            radioLearning.setChecked(true);
        }

        if (wordExists) {
            deleteWordButton.setVisibility(View.VISIBLE);
            deleteWordButton.setOnClickListener(v -> {
                dialog.dismiss();
                deleteWordFromDatabase(wordKey);
            });
        }

        saveWordButton.setOnClickListener(v -> {
            String meaning = collectMeanings(meaningInputsContainer);
            Word.State state = Word.State.LEARNING;

            if (radioLearned.isChecked()) {
                state = Word.State.LEARNED;
            } else if (radioIgnored.isChecked()) {
                state = Word.State.IGNORED;
            } else {
                // radioLearning (and anything else) = aprendiendo
                state = Word.State.LEARNING;
            }

            saveWordToDatabase(wordKey, meaning, state);
            dialog.dismiss();
        });

        dialog.show();
    }

    private void markButtonSelected(MaterialButton button, int colorRes) {
        int color = ContextCompat.getColor(this, colorRes);
        button.setBackgroundTintList(ColorStateList.valueOf(
                android.graphics.Color.TRANSPARENT));
        button.setStrokeColor(ColorStateList.valueOf(color));
        button.setTextColor(color);
        button.setStrokeWidth(dpToPx(1));
    }

    private void markButtonDeselected(MaterialButton button) {
        button.setBackgroundTintList(null);
        button.setStrokeWidth(dpToPx(1));
        button.setStrokeColor(null);
        android.util.TypedValue tv = new android.util.TypedValue();
        button.getContext().getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurface, tv, true);
        button.setTextColor(tv.data);
    }

    private void saveWordToDatabase(String word, String meaning, Word.State state) {
        pendingWordWrites++;

        Word wordObj = new Word();
        wordObj.setWord(word);
        wordObj.setMeaning(meaning);
        wordObj.setState(state);

        wordRepository.saveWord(wordObj, (success, id) -> {
            pendingWordWrites = Math.max(0, pendingWordWrites - 1);
            if (success) {
                savedWordsState.put(word, state);
                savedWordsMeaning.put(word, meaning);
            } else {
                android.widget.Toast.makeText(
                        this,
                        "No se pudo guardar la palabra.",
                        android.widget.Toast.LENGTH_SHORT
                ).show();
            }

            if (pendingWordWrites == 0 && adapter != null) {
                adapter.updateWords(new HashMap<>(savedWordsState));
            }
        });
    }

    private void deleteWordFromDatabase(String word) {
        pendingWordWrites++;
        wordRepository.deleteWordByText(word, (success, id) -> {
            pendingWordWrites = Math.max(0, pendingWordWrites - 1);
            if (success) {
                savedWordsState.remove(word);
                savedWordsMeaning.remove(word);
            } else {
                android.widget.Toast.makeText(
                        this,
                        "No se pudo eliminar la palabra.",
                        android.widget.Toast.LENGTH_SHORT
                ).show();
            }

            if (pendingWordWrites == 0 && adapter != null) {
                adapter.updateWords(new HashMap<>(savedWordsState));
            }
        });
    }

    private static String normalizeWordKey(String value) {
        if (value == null) {
            return "";
        }

        StringBuilder normalized = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char currentChar = value.charAt(i);
            if (Character.isLetter(currentChar)) {
                normalized.append(Character.toLowerCase(currentChar));
            }
        }
        return normalized.toString().trim();
    }

    private void bindMeaningsPreview(LinearLayout container, List<String> meanings) {
        container.removeAllViews();
        int visibleMeanings = Math.min(3, meanings.size());
        for (int index = 0; index < visibleMeanings; index++) {
            String meaning = meanings.get(index);
            TextView meaningView = new TextView(this);
            meaningView.setText(meaning);
            meaningView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            meaningView.setTextColor(resolveThemeColor());
            meaningView.setPadding(dpToPx(10), dpToPx(6), dpToPx(10), dpToPx(6));
            GradientDrawable meaningBackground = new GradientDrawable();
            meaningBackground.setColor(resolveThemeColor(com.google.android.material.R.attr.colorSurface));
            meaningBackground.setCornerRadius(dpToPx(6));
            meaningBackground.setStroke(dpToPx(1), resolveThemeColor(com.google.android.material.R.attr.colorOutline));
            meaningView.setBackground(meaningBackground);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            params.bottomMargin = dpToPx(3);
            meaningView.setLayoutParams(params);
            container.addView(meaningView);
        }
    }

    /** Only reachable from Manual mode: opens a real dictionary without leaving the app feel. */
    private void openDictionary(String word) {
        String url = "https://www.wordreference.com/enes/" + Uri.encode(word);
        CustomTabsIntent tabs = new CustomTabsIntent.Builder()
                .setShowTitle(false)
                .setUrlBarHidingEnabled(true)
                .setToolbarColor(resolveThemeColor(com.google.android.material.R.attr.colorSurface))
                .build();
        tabs.launchUrl(this, Uri.parse(url));
    }

    private int resolveThemeColor() {
        return resolveThemeColor(com.google.android.material.R.attr.colorOnSurface);
    }

    private int resolveThemeColor(int attribute) {
        android.util.TypedValue value = new android.util.TypedValue();
        getTheme().resolveAttribute(attribute, value, true);
        return value.data;
    }

    private void addMeaningInput(LinearLayout container, String value) {
        View inputRow = LayoutInflater.from(this).inflate(R.layout.item_meaning_input, container, false);
        TextInputEditText meaningInput = inputRow.findViewById(R.id.meaningInput);
        ImageButton removeMeaningButton = inputRow.findViewById(R.id.removeMeaningButton);

        meaningInput.setText(value);
        removeMeaningButton.setOnClickListener(v -> {
            container.removeView(inputRow);
            if (container.getChildCount() == 0) {
                addMeaningInput(container, "");
            }
        });

        container.addView(inputRow);
    }

    private String collectMeanings(LinearLayout container) {
        List<String> meanings = new ArrayList<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            View row = container.getChildAt(i);
            TextInputEditText meaningInput = row.findViewById(R.id.meaningInput);
            if (meaningInput == null || meaningInput.getText() == null) {
                continue;
            }

            String meaning = meaningInput.getText().toString().trim();
            if (!meaning.isEmpty()) {
                meanings.add(meaning);
            }
        }
        return TextUtils.join("\n", meanings);
    }

    private List<String> parseMeanings(String rawMeaning) {
        if (rawMeaning == null || rawMeaning.trim().isEmpty()) {
            return new ArrayList<>();
        }

        String normalized = rawMeaning
                .replace("\r", "\n")
                .replace("•", "\n")
                .replace(";", "\n");

        List<String> meanings = new ArrayList<>();
        for (String piece : Arrays.asList(normalized.split("\n"))) {
            String cleaned = piece.trim();
            if (!cleaned.isEmpty()) {
                meanings.add(cleaned);
            }
        }
        return meanings;
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void applySystemBarInsets(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(
                    systemBars.left,
                    systemBars.top,
                    systemBars.right,
                    systemBars.bottom
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    private void speakWord(String word) {
        if (textToSpeech != null && word != null && !word.trim().isEmpty()) {
            textToSpeech.speak(word, TextToSpeech.QUEUE_FLUSH, null, "leelo-word");
        }
    }

    @Override
    protected void onDestroy() {
        if (focusTranslationPopup != null) {
            focusTranslationPopup.dismiss();
            focusTranslationPopup = null;
        }
        if (offlineTranslator != null) {
            offlineTranslator.closeAll();
        }
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
        super.onDestroy();
    }

    private static class PageAdapter extends RecyclerView.Adapter<PageAdapter.PageViewHolder> {

        private final List<String> pages;
        private final Map<String, Word.State> wordStates = new HashMap<>();
        private final ReadingActivity activity;
        private final LruCache<Integer, CharSequence> styledPageCache;
        private float textSize;
        private boolean useSerif;
        private boolean focusMode;

        public PageAdapter(List<String> pages, float textSize, boolean useSerif,
                           Map<String, Word.State> wordStates, ReadingActivity activity,
                           boolean focusMode) {
            this.pages = pages;
            this.textSize = textSize;
            this.useSerif = useSerif;
            this.activity = activity;
            this.focusMode = focusMode;
            this.wordStates.putAll(wordStates);
            this.styledPageCache = new LruCache<>(Math.max(6, Math.min(pages.size(), 30)));
            setHasStableIds(true);
        }

        public void setFocusMode(boolean focusMode) {
            if (this.focusMode == focusMode) {
                return;
            }
            this.focusMode = focusMode;
            styledPageCache.evictAll();
            notifyVisiblePagesChanged("reading_mode");
        }

        public void setTextSize(float textSize) {
            this.textSize = textSize;
            notifyVisiblePagesChanged("text_size");
        }

        public void refreshContent(float textSize, boolean useSerif) {
            this.textSize = textSize;
            this.useSerif = useSerif;
            styledPageCache.evictAll();
            notifyDataSetChanged();
        }

        public void updateWords(Map<String, Word.State> wordStates) {
            Set<String> changedWords = new HashSet<>();
            for (Map.Entry<String, Word.State> entry : this.wordStates.entrySet()) {
                if (highlightCategory(entry.getValue())
                        != highlightCategory(wordStates.get(entry.getKey()))) {
                    changedWords.add(entry.getKey());
                }
            }
            for (Map.Entry<String, Word.State> entry : wordStates.entrySet()) {
                if (!this.wordStates.containsKey(entry.getKey())
                        && highlightCategory(entry.getValue()) != NOT_ADDED_HIGHLIGHT) {
                    changedWords.add(entry.getKey());
                }
            }

            this.wordStates.clear();
            this.wordStates.putAll(wordStates);

            if (changedWords.isEmpty() || focusMode) {
                return;
            }

            int center = activity.viewPager.getCurrentItem();
            for (int position = 0; position < pages.size(); position++) {
                String page = pages.get(position);
                if (page.startsWith(IMAGE_PAGE_PREFIX) || !containsAnyWord(page, changedWords)) {
                    continue;
                }
                styledPageCache.remove(position);
                if (position >= Math.max(0, center - 1)
                        && position <= Math.min(getItemCount() - 1, center + 1)) {
                    notifyItemChanged(position, "word_state");
                }
            }
        }

        private static final int NO_HIGHLIGHT = 0;
        private static final int NOT_ADDED_HIGHLIGHT = 1;
        private static final int LEARNING_HIGHLIGHT = 2;

        private static int highlightCategory(Word.State state) {
            if (state == Word.State.LEARNED || state == Word.State.IGNORED) {
                return NO_HIGHLIGHT;
            }
            return state == Word.State.LEARNING ? LEARNING_HIGHLIGHT : NOT_ADDED_HIGHLIGHT;
        }

        private static boolean containsAnyWord(String text, Set<String> words) {
            int index = 0;
            while (index < text.length()) {
                if (!Character.isLetter(text.charAt(index))) {
                    index++;
                    continue;
                }

                int start = index;
                while (index < text.length() && Character.isLetter(text.charAt(index))) {
                    index++;
                }
                if (words.contains(normalizeWordKey(text.substring(start, index)))) {
                    return true;
                }
            }
            return false;
        }

        private void notifyVisiblePagesChanged(String payload) {
            int center = activity.viewPager.getCurrentItem();
            for (int position = Math.max(0, center - 1);
                    position <= Math.min(getItemCount() - 1, center + 1); position++) {
                notifyItemChanged(position, payload);
            }
        }

        @Override
        public long getItemId(int position) {
            return pages.get(position).hashCode();
        }

        @NonNull
        @Override
        public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_page, parent, false);
            return new PageViewHolder(view, activity);
        }

        @Override
        public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
            String page = pages.get(position);
            if (page.startsWith(IMAGE_PAGE_PREFIX)) {
                holder.bindImage(page.substring(IMAGE_PAGE_PREFIX.length()));
            } else {
                holder.bind(getStyledPage(position), textSize, useSerif);
            }
        }

        @Override
        public void onBindViewHolder(@NonNull PageViewHolder holder, int position, @NonNull List<Object> payloads) {
            if (payloads.size() == 1 && "text_size".equals(payloads.get(0))) {
                holder.updateTextSize(textSize);
                return;
            }
            onBindViewHolder(holder, position);
        }

        @Override
        public int getItemCount() {
            return pages.size();
        }

        private CharSequence getStyledPage(int position) {
            CharSequence cachedPage = styledPageCache.get(position);
            if (cachedPage != null) {
                return cachedPage;
            }

            CharSequence styledPage = buildStyledPage(pages.get(position));
            styledPageCache.put(position, styledPage);
            return styledPage;
        }

        private CharSequence buildStyledPage(String text) {
            SpannableString spannable = new SpannableString(text);
            int textLength = text.length();
            int index = 0;

            while (index < textLength) {
                if (!Character.isLetter(text.charAt(index))) {
                    index++;
                    continue;
                }

                int start = index;
                while (index < textLength && Character.isLetter(text.charAt(index))) {
                    index++;
                }

                String cleanWord = normalizeWordKey(text.substring(start, index));
                if (cleanWord.isEmpty()) {
                    continue;
                }

                Word.State state = wordStates.get(cleanWord);
                spannable.setSpan(
                        new WordClickableSpan(activity, cleanWord),
                        start,
                        index,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                );

                int backgroundColor = focusMode
                        ? android.graphics.Color.TRANSPARENT
                        : backgroundColorForState(activity, state);
                if (backgroundColor != android.graphics.Color.TRANSPARENT) {
                    spannable.setSpan(
                            new WordHighlightSpan(
                                    backgroundColor,
                                    activity.dpToPx(1),
                                    activity.dpToPx(1),
                                    activity.dpToPx(3)
                            ),
                            start,
                            index,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    );
                }
            }

            return spannable;
        }

        /**
         * Reading-mode word colours. Exactly two highlights are used:
         * <ul>
         *   <li>color 1 ({@code word_not_added_bg}): words not added yet
         *       (no saved word, or saved but not in learning);</li>
         *   <li>color 2 ({@code word_learning_bg}): words being learned;</li>
         *   <li>no color: learned words and ignored words.</li>
         * </ul>
         */
        private static int backgroundColorForState(ReadingActivity activity, Word.State state) {
            int category = highlightCategory(state);
            if (category == NO_HIGHLIGHT) {
                return android.graphics.Color.TRANSPARENT;
            }
            if (category == LEARNING_HIGHLIGHT) {
                return ContextCompat.getColor(activity, R.color.word_learning_bg);
            }
            return ContextCompat.getColor(activity, R.color.word_not_added_bg);
        }

        private static final class WordHighlightSpan extends ReplacementSpan {
            private final float horizontalPadding;
            private final float verticalPadding;
            private final float cornerRadius;
            private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            private WordHighlightSpan(
                    int backgroundColor,
                    float horizontalPadding,
                    float verticalPadding,
                    float cornerRadius
            ) {
                this.horizontalPadding = horizontalPadding;
                this.verticalPadding = verticalPadding;
                this.cornerRadius = cornerRadius;
                backgroundPaint.setColor(backgroundColor);
            }

            @Override
            public int getSize(
                    Paint paint,
                    CharSequence text,
                    int start,
                    int end,
                    Paint.FontMetricsInt fontMetrics
            ) {
                return (int) Math.ceil(paint.measureText(text, start, end));
            }

            @Override
            public void draw(
                    Canvas canvas,
                    CharSequence text,
                    int start,
                    int end,
                    float x,
                    int top,
                    int baseline,
                    int bottom,
                    Paint paint
            ) {
                float textWidth = paint.measureText(text, start, end);
                Paint.FontMetricsInt fontMetrics = paint.getFontMetricsInt();
                float backgroundTop = baseline + fontMetrics.ascent - verticalPadding;
                float backgroundBottom = baseline + fontMetrics.descent + verticalPadding;

                canvas.drawRoundRect(
                        x - horizontalPadding,
                        backgroundTop,
                        x + textWidth + horizontalPadding,
                        backgroundBottom,
                        cornerRadius,
                        cornerRadius,
                        backgroundPaint
                );
                canvas.drawText(text, start, end, x, baseline, paint);
            }
        }

        static class PageViewHolder extends RecyclerView.ViewHolder {
            private final TextView pageText;
            private final ImageView pageImage;
            private final ReadingActivity activity;

            public PageViewHolder(@NonNull View itemView, ReadingActivity activity) {
                super(itemView);
                this.activity = activity;
                pageText = itemView.findViewById(R.id.pageText);
                pageImage = itemView.findViewById(R.id.pageImage);
                pageText.setMovementMethod(LinkMovementMethod.getInstance());
                pageText.setHighlightColor(android.graphics.Color.TRANSPARENT);
                pageImage.setOnClickListener(view -> {
                    Object path = pageImage.getTag();
                    if (path instanceof String) {
                        activity.showImageDialog((String) path);
                    }
                });

                GestureDetector focusDetector = new GestureDetector(itemView.getContext(),
                        new GestureDetector.SimpleOnGestureListener() {
                            @Override
                            public boolean onSingleTapConfirmed(MotionEvent event) {
                                activity.handleReaderTap(event.getX(), event.getY(), pageText);
                                return false;
                            }
                        });
                pageText.setOnTouchListener((view, event) -> {
                    focusDetector.onTouchEvent(event);
                    return false;
                });

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    pageText.setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY);
                }
            }

            public void bind(CharSequence text, float textSize, boolean useSerif) {
                pageImage.setVisibility(View.GONE);
                pageText.setVisibility(View.VISIBLE);
                pageText.setTypeface(useSerif ? Typeface.SERIF : Typeface.SANS_SERIF);
                pageText.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
                pageText.setText(text);
            }

            public void bindImage(String path) {
                pageText.setVisibility(View.GONE);
                pageImage.setVisibility(View.VISIBLE);
                pageImage.setTag(path);
                pageImage.setImageBitmap(activity.decodeImage(
                        new File(activity.getFilesDir(), path)
                ));
            }

            public void updateTextSize(float textSize) {
                pageText.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
            }
        }

        private static class WordClickableSpan extends ClickableSpan {
            private final ReadingActivity activity;
            private final String word;

            private WordClickableSpan(ReadingActivity activity, String word) {
                this.activity = activity;
                this.word = word;
            }

            @Override
            public void onClick(@NonNull View widget) {
                activity.lastWordClickAt = System.currentTimeMillis();
                activity.showWordDialog(word, widget, this);
            }

            @Override
            public void updateDrawState(@NonNull TextPaint ds) {
                super.updateDrawState(ds);
                // No underline: word status is shown with background colours only
                // (color 1 = not added, color 2 = learning, no color = learned/ignored).
                ds.setUnderlineText(false);
                android.util.TypedValue tv = new android.util.TypedValue();
                activity.getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurface, tv, true);
                ds.setColor(tv.data);
            }
        }
    }
}
