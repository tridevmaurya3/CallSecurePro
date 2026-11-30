package com.tridev.callsecurepro.ui.contacts;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.telephony.PhoneNumberUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.tridev.callsecurepro.R;
import com.tridev.callsecurepro.databinding.FragmentContactsBinding;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ContactsFragment extends Fragment {

    private FragmentContactsBinding binding;
    private ContactsAdapter contactsAdapter;
    private ExecutorService contactLoader;
    private boolean loadingContacts;
    private boolean hasFavorites;

    private final ActivityResultLauncher<String> contactsPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (binding == null) {
                            return;
                        }
                        if (granted) {
                            showContactsContent();
                            loadContacts();
                        } else {
                            showPermissionState();
                        }
                    }
            );

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        binding = FragmentContactsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        contactLoader = Executors.newSingleThreadExecutor();
        contactsAdapter = new ContactsAdapter(new ContactsAdapter.Listener() {
            @Override
            public void onOpenProfile(@NonNull ContactListItem contact) {
                openContactProfile(contact);
            }

            @Override
            public void onCall(@NonNull ContactListItem contact) {
                openDialerForContact(contact);
            }

            @Override
            public void onMessage(@NonNull ContactListItem contact) {
                openMessageForContact(contact);
            }
        });

        binding.contactsRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.contactsRecyclerView.setAdapter(contactsAdapter);
        binding.contactsRecyclerView.setHasFixedSize(false);

        binding.allowContactsButton.setOnClickListener(view1 ->
                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        );

        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                // No action required.
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // Filtering is performed after the text change is complete.
            }

            @Override
            public void afterTextChanged(Editable editable) {
                if (contactsAdapter == null) {
                    return;
                }
                String query = editable == null ? "" : editable.toString();
                int visibleCount = contactsAdapter.filter(query);
                binding.favoritesSection.setVisibility(hasFavorites && query.trim().isEmpty() ? View.VISIBLE : View.GONE);
                updateVisibleContactCount(visibleCount);
                updateEmptyState(visibleCount, !query.trim().isEmpty());
            }
        });

        refreshPermissionAndContacts();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null) {
            refreshPermissionAndContacts();
        }
    }

    private void refreshPermissionAndContacts() {
        if (hasContactsPermission()) {
            showContactsContent();
            loadContacts();
        } else {
            showPermissionState();
        }
    }

    private boolean hasContactsPermission() {
        return ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermissionState() {
        binding.permissionCard.setVisibility(View.VISIBLE);
        binding.favoritesSection.setVisibility(View.GONE);
        binding.favoritesRow.removeAllViews();
        hasFavorites = false;
        binding.searchInputLayout.setVisibility(View.GONE);
        binding.listMetaRow.setVisibility(View.GONE);
        binding.contactsRecyclerView.setVisibility(View.GONE);
        binding.loadingIndicator.setVisibility(View.GONE);
        binding.emptyState.setVisibility(View.GONE);
        loadingContacts = false;
    }

    private void showContactsContent() {
        binding.permissionCard.setVisibility(View.GONE);
        binding.searchInputLayout.setVisibility(View.VISIBLE);
        binding.listMetaRow.setVisibility(View.VISIBLE);
        binding.contactsRecyclerView.setVisibility(View.VISIBLE);
    }

    private void loadContacts() {
        if (loadingContacts || contactLoader == null || contactLoader.isShutdown()) {
            return;
        }

        loadingContacts = true;
        binding.loadingIndicator.setVisibility(View.VISIBLE);
        binding.emptyState.setVisibility(View.GONE);

        contactLoader.execute(() -> {
            List<ContactListItem> contacts = queryDeviceContacts();

            if (!isAdded()) {
                return;
            }

            requireActivity().runOnUiThread(() -> {
                if (binding == null) {
                    return;
                }

                loadingContacts = false;
                binding.loadingIndicator.setVisibility(View.GONE);

                renderFavorites(contacts);
                int totalCount = contactsAdapter.setContacts(contacts);
                CharSequence currentQuery = binding.searchInput.getText();
                String query = currentQuery == null ? "" : currentQuery.toString();
                int visibleCount = contactsAdapter.filter(query);
                binding.favoritesSection.setVisibility(hasFavorites && query.trim().isEmpty() ? View.VISIBLE : View.GONE);

                updateVisibleContactCount(visibleCount);
                updateEmptyState(visibleCount, !query.trim().isEmpty());

                if (totalCount > 0) {
                    binding.contactsRecyclerView.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    @NonNull
    private List<ContactListItem> queryDeviceContacts() {
        Map<Long, MutableContact> contactMap = new LinkedHashMap<>();

        String[] projection = new String[]{
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.Contacts.STARRED
        };

        String sortOrder = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                + " COLLATE LOCALIZED ASC";

        try (Cursor cursor = requireContext().getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
        )) {
            if (cursor == null) {
                return new ArrayList<>();
            }

            int contactIdIndex = cursor.getColumnIndex(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID
            );
            int nameIndex = cursor.getColumnIndex(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            );
            int numberIndex = cursor.getColumnIndex(
                    ContactsContract.CommonDataKinds.Phone.NUMBER
            );
            int starredIndex = cursor.getColumnIndex(ContactsContract.Contacts.STARRED);

            while (cursor.moveToNext()) {
                if (contactIdIndex < 0 || numberIndex < 0) {
                    continue;
                }

                long contactId = cursor.getLong(contactIdIndex);
                String number = cursor.getString(numberIndex);
                if (number == null || number.trim().isEmpty()) {
                    continue;
                }

                String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
                if (name == null || name.trim().isEmpty()) {
                    name = number;
                }

                boolean favorite = starredIndex >= 0 && cursor.getInt(starredIndex) == 1;
                MutableContact mutableContact = contactMap.get(contactId);
                if (mutableContact == null) {
                    mutableContact = new MutableContact(contactId, name.trim(), favorite);
                    contactMap.put(contactId, mutableContact);
                } else if (favorite) {
                    mutableContact.favorite = true;
                }
                mutableContact.addNumber(number.trim());
            }
        } catch (SecurityException ignored) {
            return new ArrayList<>();
        }

        List<ContactListItem> contacts = new ArrayList<>();
        for (MutableContact mutableContact : contactMap.values()) {
            if (!mutableContact.numbers.isEmpty()) {
                contacts.add(mutableContact.toItem());
            }
        }

        contacts.sort(
                Comparator.comparing(ContactListItem::getDisplayName, String.CASE_INSENSITIVE_ORDER)
        );
        return contacts;
    }

    private int favoriteDp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void renderFavorites(List<ContactListItem> contacts) {
        binding.favoritesRow.removeAllViews();
        hasFavorites = false;
        for (ContactListItem contact : contacts) {
            if (!contact.isFavorite()) continue;
            hasFavorites = true;
            android.widget.LinearLayout tile = new android.widget.LinearLayout(requireContext());
            tile.setOrientation(android.widget.LinearLayout.VERTICAL);
            tile.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            tile.setPadding(favoriteDp(8), favoriteDp(8), favoriteDp(8), favoriteDp(8));
            android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
            boolean dark = com.tridev.callsecurepro.theme.AppVisualThemeManager.isDarkBackground(requireContext());
            card.setColor(dark ? 0xFF24374B : 0xFFF7FAFF);
            card.setCornerRadius(favoriteDp(14));
            card.setStroke(favoriteDp(1), dark ? 0xFF45566A : 0xFFDCE6F1);
            tile.setBackground(card);
            android.widget.FrameLayout avatar = new android.widget.FrameLayout(requireContext());
            android.widget.TextView initial = new android.widget.TextView(requireContext());
            initial.setGravity(android.view.Gravity.CENTER);
            initial.setText(contact.getInitial());
            initial.setTextSize(18);
            initial.setTextColor(0xFF0F6CBD);
            initial.setBackgroundResource(R.drawable.bg_contact_avatar);
            avatar.addView(initial, new android.widget.FrameLayout.LayoutParams(-1,-1));
            android.widget.ImageView photo = new android.widget.ImageView(requireContext());
            photo.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            photo.setBackgroundResource(R.drawable.bg_contact_avatar);
            photo.setClipToOutline(true);
            avatar.addView(photo,new android.widget.FrameLayout.LayoutParams(-1,-1));
            // Load actual contact thumbnail off the UI thread.
            if (contactLoader != null && !contactLoader.isShutdown()) {
                android.content.Context context = requireContext().getApplicationContext();
                contactLoader.execute(() -> {
                    android.graphics.Bitmap bitmap = null;
                    android.net.Uri uri = android.content.ContentUris.withAppendedId(
                            ContactsContract.Contacts.CONTENT_URI, contact.getContactId());
                    try (java.io.InputStream stream = ContactsContract.Contacts.openContactPhotoInputStream(
                            context.getContentResolver(), uri)) {
                        if (stream != null) bitmap = android.graphics.BitmapFactory.decodeStream(stream);
                    } catch (Exception ignored) {}
                    android.graphics.Bitmap image = bitmap;
                    if (image != null) photo.post(() -> { photo.setImageBitmap(image); initial.setVisibility(View.INVISIBLE); });
                });
            }
            tile.addView(avatar,new android.widget.LinearLayout.LayoutParams(favoriteDp(46),favoriteDp(46)));
            android.widget.TextView name = new android.widget.TextView(requireContext());
            name.setText(contact.getDisplayName());
            name.setTextColor(dark ? 0xFFFFFFFF : 0xFF172033);
            name.setTextSize(13);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            name.setMaxLines(1); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(android.view.Gravity.CENTER);
            tile.addView(name,new android.widget.LinearLayout.LayoutParams(-1,-2));
            android.widget.TextView number = new android.widget.TextView(requireContext());
            number.setText(contact.getPhoneNumber()); number.setTextSize(11);
            number.setGravity(android.view.Gravity.CENTER);
            number.setTextColor(dark ? 0xFFDCEEFF : 0xFF536174);
            number.setMaxLines(2);
            tile.addView(number,new android.widget.LinearLayout.LayoutParams(-1,-2));
            android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(favoriteDp(126),-2);
            params.setMarginEnd(favoriteDp(8));
            binding.favoritesRow.addView(tile,params);
            tile.setOnClickListener(v -> openContactProfile(contact));
        }
    }

    private void updateVisibleContactCount(int count) {
        binding.contactCount.setText(getString(R.string.contacts_count_format, count));
    }

    private void updateEmptyState(int visibleCount, boolean hasSearchQuery) {
        if (visibleCount > 0) {
            binding.emptyState.setVisibility(View.GONE);
            binding.contactsRecyclerView.setVisibility(View.VISIBLE);
            return;
        }

        binding.contactsRecyclerView.setVisibility(View.GONE);
        binding.emptyState.setVisibility(View.VISIBLE);

        if (hasSearchQuery && contactsAdapter.getTotalContactCount() > 0) {
            binding.emptyTitle.setText(R.string.contacts_search_empty_title);
            binding.emptyBody.setText(R.string.contacts_search_empty_body);
        } else {
            binding.emptyTitle.setText(R.string.contacts_empty_title);
            binding.emptyBody.setText(R.string.contacts_empty_body);
        }
    }

    private void openContactProfile(@NonNull ContactListItem contact) {
        Intent intent = new Intent(requireContext(), ContactProfileActivity.class);
        intent.putExtra(ContactProfileActivity.EXTRA_CONTACT_ID, contact.getContactId());
        startActivity(intent);
    }

    private void openDialerForContact(@NonNull ContactListItem contact) {
        openDialer(contact.getPhoneNumber());
    }

    private void openMessageForContact(@NonNull ContactListItem contact) {
        String number = contact.getPhoneNumber();
        if (number.isEmpty()) {
            return;
        }

        Intent messageIntent = new Intent(
                Intent.ACTION_SENDTO,
                Uri.fromParts("smsto", number, null)
        );
        try {
            startActivity(messageIntent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(requireContext(), R.string.contacts_dial_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void openDialer(@NonNull String number) {
        Intent dialIntent = new Intent(
                Intent.ACTION_DIAL,
                Uri.fromParts("tel", number, null)
        );

        try {
            startActivity(dialIntent);
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(
                    requireContext(),
                    R.string.contacts_dial_error,
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    @Override
    public void onDestroyView() {
        if (contactLoader != null) {
            contactLoader.shutdownNow();
            contactLoader = null;
        }
        loadingContacts = false;
        contactsAdapter = null;
        binding = null;
        super.onDestroyView();
    }

    private static final class MutableContact {
        private final long contactId;
        @NonNull
        private final String name;
        private boolean favorite;
        @NonNull
        private final List<String> numbers = new ArrayList<>();
        @NonNull
        private final Set<String> normalizedNumbers = new LinkedHashSet<>();

        private MutableContact(long contactId, @NonNull String name, boolean favorite) {
            this.contactId = contactId;
            this.name = name;
            this.favorite = favorite;
        }

        private void addNumber(@NonNull String number) {
            String normalized = PhoneNumberUtils.normalizeNumber(number);
            String key = normalized == null || normalized.isEmpty() ? number : normalized;
            if (normalizedNumbers.add(key)) {
                numbers.add(number);
            }
        }

        @NonNull
        private ContactListItem toItem() {
            return new ContactListItem(contactId, name, numbers, favorite);
        }
    }
}
