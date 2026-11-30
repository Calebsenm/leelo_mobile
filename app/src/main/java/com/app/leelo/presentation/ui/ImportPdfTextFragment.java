package com.app.leelo.presentation.ui;

import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.provider.OpenableColumns;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import com.app.leelo.R;
import com.app.leelo.data.PdfBookExtractor;
import com.app.leelo.domain.repository.TextRepository;
import com.app.leelo.domain.model.Text;
import com.google.android.material.button.MaterialButton;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import java.io.InputStream;
import java.io.File;
import java.time.LocalDate;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.UUID;

public class ImportPdfTextFragment extends Fragment {

    private LinearLayout selectLayout;
    private LinearLayout loadingLayout;
    private LinearLayout readyLayout;
    private MaterialButton selectButton;
    private MaterialButton saveButton;
    private Uri selectedPdfUri;
    private String extractedText;
    private File imageDirectory;
    private TextRepository repository;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static boolean pdfBoxInitialized = false;

    private final ActivityResultLauncher<String[]> pickPdfLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
                if (uri != null) {
                    selectedPdfUri = uri;
                    processPdf(uri);
                }
            }
    );

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initPdfBox();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_import_pdf_text, container, false);
        initViews(view);
        initRepository();
        setupListeners(view);
        return view;
    }

    private void initPdfBox() {
        if (!pdfBoxInitialized && getContext() != null) {
            PDFBoxResourceLoader.init(requireContext().getApplicationContext());
            pdfBoxInitialized = true;
        }
    }

    private void initViews(View view) {
        selectLayout = view.findViewById(R.id.selectLayout);
        loadingLayout = view.findViewById(R.id.loadingLayout);
        readyLayout = view.findViewById(R.id.readyLayout);
        selectButton = view.findViewById(R.id.btnSelectPdf);
        saveButton = view.findViewById(R.id.saveButton);
    }

    private void initRepository() {
        if (getContext() != null) {
            repository = TextRepository.RepositoryProvider.getInstance(getContext());
        }
    }

    private void setupListeners(View view) {
        view.findViewById(R.id.backButton).setOnClickListener(v -> navigateToHome());
        selectButton.setOnClickListener(v -> openPdfPicker());
        saveButton.setOnClickListener(v -> saveText());
    }

    private void openPdfPicker() {
        pickPdfLauncher.launch(new String[]{"application/pdf"});
    }

    private void processPdf(Uri uri) {
        showState(State.PROCESSING);
        File booksDirectory = new File(requireContext().getFilesDir(), "pdf-books");
        imageDirectory = new File(booksDirectory, UUID.randomUUID().toString());
        File pendingImageDirectory = imageDirectory;
        android.content.Context appContext = requireContext().getApplicationContext();
        androidx.fragment.app.FragmentActivity activity = requireActivity();

        executor.execute(() -> {
            try (InputStream inputStream = appContext.getContentResolver().openInputStream(uri)) {
                if (inputStream == null) {
                    throw new Exception("No se puede leer el archivo");
                }

                String content = PdfBookExtractor.extract(inputStream, pendingImageDirectory);

                activity.runOnUiThread(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    extractedText = content;
                    onPdfProcessed();
                });

            } catch (Exception e) {
                deleteDirectory(pendingImageDirectory);
                activity.runOnUiThread(() -> {
                    if (isAdded()) {
                        onError(e.getMessage());
                    }
                });
            }
        });
    }

    private void onPdfProcessed() {
        showState(State.READY);
    }

    private void onError(String message) {
        showState(State.SELECT);
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
    }

    private void saveText() {
        if (extractedText == null || extractedText.isEmpty()) {
            Toast.makeText(requireContext(), "No hay texto para guardar", Toast.LENGTH_SHORT).show();
            return;
        }

        Text text = new Text();
        text.setTitle(generateFileName());
        text.setContent(extractedText);
        text.setCreationDate(LocalDate.now());

        repository.insertText(text, (success, id) -> requireActivity().runOnUiThread(() -> {
            if (success) {
                Toast.makeText(requireContext(), "Texto guardado", Toast.LENGTH_SHORT).show();
                navigateToHome();
            } else {
                deleteDirectory(imageDirectory);
                Toast.makeText(requireContext(), "Error al guardar", Toast.LENGTH_SHORT).show();
            }
        }));
    }

    private void deleteDirectory(File directory) {
        if (directory == null || !directory.isDirectory()) {
            return;
        }
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) {
                    if (!file.delete()) {
                        Log.w("ImportPdfText", "No se pudo eliminar una ilustración temporal");
                    }
                }
            }
        }
        if (!directory.delete()) {
            Log.w("ImportPdfText", "No se pudo eliminar la carpeta temporal de ilustraciones");
        }
    }

    private String generateFileName() {
        String name = null;
        if (selectedPdfUri != null) {
            try (android.database.Cursor cursor = requireContext().getContentResolver().query(
                    selectedPdfUri,
                    new String[]{OpenableColumns.DISPLAY_NAME},
                    null,
                    null,
                    null
            )) {
                if (cursor != null && cursor.moveToFirst()) {
                    int columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (columnIndex >= 0) {
                        name = cursor.getString(columnIndex);
                    }
                }
            } catch (RuntimeException e) {
                Log.w("ImportPdfText", "No se pudo leer el nombre del PDF", e);
            }
        }

        if (name == null || name.trim().isEmpty()) {
            name = selectedPdfUri != null ? selectedPdfUri.getLastPathSegment() : null;
        }
        if (name == null) {
            return "PDF Extraído";
        }

        name = name.trim();
        int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (separator >= 0) {
            name = name.substring(separator + 1);
        }
        if (name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            name = name.substring(0, name.length() - 4).trim();
        }
        return name.isEmpty() ? "PDF Extraído" : name;
    }

    private void navigateToHome() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).navigateToTexts();
        }
    }

    private void showState(State state) {
        selectLayout.setVisibility(state == State.SELECT ? View.VISIBLE : View.GONE);
        loadingLayout.setVisibility(state == State.PROCESSING ? View.VISIBLE : View.GONE);
        readyLayout.setVisibility(state == State.READY ? View.VISIBLE : View.GONE);
    }

    private enum State {
        SELECT, PROCESSING, READY
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }
}
