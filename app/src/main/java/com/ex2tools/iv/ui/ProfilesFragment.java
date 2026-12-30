package com.ex2tools.iv.ui;

import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.R;
import com.ex2tools.iv.profiles.ProfileStore;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Раздел «Профили»: именованные снимки настроек приложения. */
public final class ProfilesFragment extends Fragment {

    private TextView activeName;
    private TextView activeNote;
    private TextView empty;
    private LinearLayout list;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_profiles, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        activeName = view.findViewById(R.id.profilesActiveName);
        activeNote = view.findViewById(R.id.profilesActiveNote);
        empty = view.findViewById(R.id.profilesEmpty);
        list = view.findViewById(R.id.profilesList);
        view.findViewById(R.id.profilesCreate).setOnClickListener(v -> showCreateDialog());
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (!isAdded() || list == null) return;
        Context c = requireContext();
        List<ProfileStore.Profile> profiles = ProfileStore.list(c);
        ProfileStore.Profile active = ProfileStore.active(c);
        if (active == null) {
            activeName.setText(R.string.profiles_none);
            activeNote.setText(R.string.profiles_active_note);
        } else {
            activeName.setText(active.name);
            activeNote.setText(R.string.profiles_active_note_selected);
        }
        list.removeAllViews();
        empty.setVisibility(profiles.isEmpty() ? View.VISIBLE : View.GONE);
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
        LayoutInflater inflater = LayoutInflater.from(c);
        for (final ProfileStore.Profile profile : profiles) {
            View row = inflater.inflate(R.layout.item_profile, list, false);
            TextView name = row.findViewById(R.id.profileName);
            name.setText(profile.name);
            TextView info = row.findViewById(R.id.profileInfo);
            info.setText(getString(R.string.profiles_info,
                    fmt.format(new Date(profile.createdAt))));
            View badge = row.findViewById(R.id.profileBadge);
            badge.setVisibility(active != null && active.id.equals(profile.id)
                    ? View.VISIBLE : View.GONE);

            MaterialButton apply = row.findViewById(R.id.profileApply);
            apply.setOnClickListener(v -> {
                if (ProfileStore.apply(requireContext(), profile.id)) {
                    Toast.makeText(requireContext(),
                            getString(R.string.profiles_applied, profile.name),
                            Toast.LENGTH_SHORT).show();
                    refresh();
                } else {
                    Toast.makeText(requireContext(), R.string.profiles_apply_failed,
                            Toast.LENGTH_SHORT).show();
                }
            });
            MaterialButton update = row.findViewById(R.id.profileUpdate);
            update.setOnClickListener(v -> confirmUpdate(profile));
            MaterialButton rename = row.findViewById(R.id.profileRename);
            rename.setOnClickListener(v -> showRenameDialog(profile));
            MaterialButton delete = row.findViewById(R.id.profileDelete);
            delete.setOnClickListener(v -> confirmDelete(profile));
            list.addView(row);
        }
    }

    private void showCreateDialog() {
        if (!isAdded()) return;
        Context c = requireContext();
        int count = ProfileStore.list(c).size();
        if (count >= ProfileStore.MAX_PROFILES) {
            Toast.makeText(c, getString(R.string.profiles_limit, ProfileStore.MAX_PROFILES),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        showNameDialog(R.string.profiles_create_title, "", name -> {
            ProfileStore.Profile created = ProfileStore.create(requireContext(), name);
            if (created == null) {
                Toast.makeText(requireContext(), R.string.profiles_create_failed,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(requireContext(),
                    getString(R.string.profiles_created, created.name),
                    Toast.LENGTH_SHORT).show();
            refresh();
        });
    }

    private void showRenameDialog(final ProfileStore.Profile profile) {
        showNameDialog(R.string.profiles_rename_title, profile.name, name -> {
            if (ProfileStore.rename(requireContext(), profile.id, name)) {
                Toast.makeText(requireContext(), R.string.profiles_renamed,
                        Toast.LENGTH_SHORT).show();
                refresh();
            }
        });
    }

    private void confirmUpdate(final ProfileStore.Profile profile) {
        if (!isAdded()) return;
        FlymeDialog.showConfirm(requireContext(),
                getString(R.string.profiles_update_confirm_title),
                getString(R.string.profiles_update_confirm_msg, profile.name),
                getString(R.string.yes), getString(R.string.cancel),
                () -> {
                    if (ProfileStore.overwrite(requireContext(), profile.id)) {
                        Toast.makeText(requireContext(), R.string.profiles_updated,
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    }
                });
    }

    private void confirmDelete(final ProfileStore.Profile profile) {
        if (!isAdded()) return;
        FlymeDialog.showConfirm(requireContext(),
                getString(R.string.profiles_delete_confirm_title),
                getString(R.string.profiles_delete_confirm_msg, profile.name),
                getString(R.string.yes), getString(R.string.cancel),
                () -> {
                    if (ProfileStore.delete(requireContext(), profile.id)) {
                        Toast.makeText(requireContext(), R.string.profiles_deleted,
                                Toast.LENGTH_SHORT).show();
                        refresh();
                    }
                });
    }

    private void showNameDialog(int titleRes, String initial, final Consumer<String> onOk) {
        if (!isAdded()) return;
        final Context c = requireContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);
        final EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setHint(R.string.profiles_name_hint);
        input.setText(initial == null ? "" : initial);
        input.setSelection(input.getText().length());
        input.setTextColor(c.getColor(R.color.flyme_label_level1));
        input.setHintTextColor(c.getColor(R.color.flyme_label_level2));
        input.setTextSize(21f);
        box.addView(input);
        new FlymeDialogBuilder(c)
                .setTitle(titleRes)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.journey_save, (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) {
                        Toast.makeText(c, R.string.profiles_name_required,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    onOk.accept(value);
                })
                .show();
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }
}
