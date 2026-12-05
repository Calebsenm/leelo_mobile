package com.app.leelo.presentation.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.app.leelo.R;
import com.app.leelo.domain.repository.TextRepository;
import com.app.leelo.domain.model.Text;
import com.app.leelo.presentation.viewmodel.TextViewModel;
import com.app.leelo.presentation.viewmodel.ViewModelFactory;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputLayout;

public class AddTextFragment extends Fragment {

    private EditText titleEditText, contentEditText;
    private TextInputLayout titleInputLayout, contentInputLayout;
    private MaterialButton saveButton;
    private boolean isEditMode = false;
    private boolean isSaving = false;
    private long editId = -1;
    private TextViewModel viewModel;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextRepository repo = TextRepository.RepositoryProvider.getInstance(requireContext());
        viewModel = new ViewModelProvider(this, new ViewModelFactory(repo))
                .get(TextViewModel.class);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_add_text, container, false);

        titleEditText = view.findViewById(R.id.inputTittle);
        contentEditText = view.findViewById(R.id.inputText);
        titleInputLayout = view.findViewById(R.id.titleInputLayout);
        contentInputLayout = view.findViewById(R.id.contentInputLayout);
        clearErrorOnEdit(titleEditText, titleInputLayout);
        clearErrorOnEdit(contentEditText, contentInputLayout);
        saveButton = view.findViewById(R.id.save_text_button);

        Bundle args = getArguments();
        if (args != null && args.containsKey("id")) {
            isEditMode = true;
            editId = args.getLong("id", -1);
            loadTextForEditing(editId);
        }

        view.findViewById(R.id.backButton).setOnClickListener(v -> navigateBack());
        saveButton.setOnClickListener(v -> saveText());
        return view;
    }

    private void saveText() {
        if (isSaving) {
            return;
        }

        String title = titleEditText.getText().toString().trim();
        String content = contentEditText.getText().toString().trim();

        boolean hasTitle = !title.isEmpty();
        boolean hasContent = !content.isEmpty();
        titleInputLayout.setError(hasTitle ? null : "Escribe un título");
        contentInputLayout.setError(hasContent ? null : "Escribe el texto");

        if (!hasTitle || !hasContent) {
            Toast.makeText(requireContext(), "Completa el título y el texto", Toast.LENGTH_SHORT).show();
            if (!hasTitle) {
                titleEditText.requestFocus();
            } else {
                contentEditText.requestFocus();
            }
            return;
        }

        Text text = new Text();
        text.setTitle(title);
        text.setContent(content);

        isSaving = true;
        saveButton.setEnabled(false);
        saveButton.setText("Guardando…");

        TextRepository.OnOperationCallback callback = (success, id) -> {
            if (!isAdded()) {
                return;
            }
            if (!success) {
                isSaving = false;
                saveButton.setEnabled(true);
                saveButton.setText("Guardar");
                Toast.makeText(requireContext(), "No se pudo guardar. Inténtalo de nuevo.", Toast.LENGTH_SHORT).show();
                return;
            }
            showSaveConfirmation();
        };

        if (isEditMode) {
            text.setId(editId);
            viewModel.updateText(text, callback);
        } else {
            viewModel.insertText(text, callback);
        }
    }

    private void showSaveConfirmation() {
        Toast.makeText(
                requireContext(),
                isEditMode ? "Cambios guardados" : "Texto guardado",
                Toast.LENGTH_SHORT
        ).show();
        navigateBack();
    }

    private void clearErrorOnEdit(EditText editText, TextInputLayout inputLayout) {
        editText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                inputLayout.setError(null);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private void loadTextForEditing(long id) {
        viewModel.getTextById(id).observe(getViewLifecycleOwner(), text -> {
            if (text != null) {
                titleEditText.setText(text.title);
                contentEditText.setText(text.content);
            } else {
                Toast.makeText(getContext(), "Texto no encontrado", Toast.LENGTH_SHORT).show();
                navigateBack();
            }
        });
    }

    private void navigateBack() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).navigateToTexts();
        }
    }
}
