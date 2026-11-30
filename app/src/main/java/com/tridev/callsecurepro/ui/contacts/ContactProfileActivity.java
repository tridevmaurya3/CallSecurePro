package com.tridev.callsecurepro.ui.contacts;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.telephony.PhoneNumberUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.tridev.callsecurepro.R;
import com.tridev.callsecurepro.databinding.ActivityContactProfileBinding;
import com.tridev.callsecurepro.ui.lookup.NumberLookupActivity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ContactProfileActivity extends AppCompatActivity {

    public static final String EXTRA_CONTACT_ID =
            "com.tridev.callsecurepro.extra.CONTACT_ID";

    private ActivityContactProfileBinding binding;
    private ExecutorService contactExecutor;
    private long contactId = -1L;
    @Nullable
    private ContactProfile loadedProfile;
    private boolean pendingFavoriteState;

    private final ActivityResultLauncher<String> writeContactsPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted) {
                            updateFavorite(pendingFavoriteState);
                        } else {
                            Toast.makeText(
                                    this,
                                    R.string.contacts_profile_write_denied,
                                    Toast.LENGTH_SHORT
                            ).show();
                        }
                    }
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);
        binding = ActivityContactProfileBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applySystemInsets();

        contactExecutor = Executors.newSingleThreadExecutor();
        contactId = getIntent().getLongExtra(EXTRA_CONTACT_ID, -1L);

        binding.backButton.setOnClickListener(view -> finish());
        binding.favoriteButton.setOnClickListener(view -> requestFavoriteToggle());
        binding.callButton.setOnClickListener(view -> withPrimaryNumber(this::openDialer));
        binding.messageButton.setOnClickListener(view -> withPrimaryNumber(this::openMessage));
        binding.profileEditButton.setOnClickListener(view -> openSystemContact(true));
        binding.profileVideoButton.setOnClickListener(view -> {
            toast("Choose video calling in Contacts if supported.");
            openSystemContact(false);
        });
        binding.profileHeaderFavorite.setOnClickListener(view -> requestFavoriteToggle());
        binding.profileMoreButton.setOnClickListener(view -> showProfileMenu());
        binding.profileEmailButton.setOnClickListener(view -> sendEmail());
        binding.profilePhoto.setClipToOutline(true);

        loadContact();
    }

    @Override protected void onRestart() {
        super.onRestart();
        if(binding!=null)loadContact();
    }

    private void applySystemInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.contactProfileRoot, (view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
            );
            view.setPadding(
                    Math.max(view.getPaddingLeft(), bars.left),
                    Math.max(view.getPaddingTop(), bars.top),
                    Math.max(view.getPaddingRight(), bars.right),
                    Math.max(view.getPaddingBottom(), bars.bottom)
            );
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.contactProfileRoot);
    }

    private void loadContact() {
        if (contactId < 0L
                || ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                != PackageManager.PERMISSION_GRANTED
                || contactExecutor == null
                || contactExecutor.isShutdown()) {
            showError(R.string.contacts_profile_not_found);
            return;
        }

        showLoading(true);
        contactExecutor.execute(() -> {
            ContactProfile profile = queryContact(contactId);
            runOnUiThread(() -> {
                if (binding == null) {
                    return;
                }
                showLoading(false);
                if (profile == null) {
                    showError(R.string.contacts_profile_not_found);
                    return;
                }
                loadedProfile = profile;
                renderProfile(profile);
            });
        });
    }

    @Nullable
    private ContactProfile queryContact(long id) {
        String name = null;
        boolean favorite = false;

        try (Cursor cursor = getContentResolver().query(
                ContactsContract.Contacts.CONTENT_URI,
                new String[]{
                        ContactsContract.Contacts.DISPLAY_NAME,
                        ContactsContract.Contacts.STARRED
                },
                ContactsContract.Contacts._ID + " = ?",
                new String[]{String.valueOf(id)},
                null
        )) {
            if (cursor == null || !cursor.moveToFirst()) {
                return null;
            }
            int nameIndex = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME);
            int starredIndex = cursor.getColumnIndex(ContactsContract.Contacts.STARRED);
            name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
            favorite = starredIndex >= 0 && cursor.getInt(starredIndex) == 1;
        } catch (SecurityException ignored) {
            return null;
        }

        List<String> numbers = new ArrayList<>();
        Set<String> normalizedNumbers = new LinkedHashSet<>();
        String sortOrder = ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY + " DESC, "
                + ContactsContract.CommonDataKinds.Phone.IS_PRIMARY + " DESC";

        try (Cursor cursor = getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                new String[]{String.valueOf(id)},
                sortOrder
        )) {
            if (cursor != null) {
                int numberIndex = cursor.getColumnIndex(
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                );
                while (cursor.moveToNext() && numberIndex >= 0) {
                    String number = cursor.getString(numberIndex);
                    if (number == null || number.trim().isEmpty()) {
                        continue;
                    }
                    String trimmed = number.trim();
                    String normalized = PhoneNumberUtils.normalizeNumber(trimmed);
                    String key = normalized == null || normalized.isEmpty() ? trimmed : normalized;
                    if (normalizedNumbers.add(key)) {
                        numbers.add(trimmed);
                    }
                }
            }
        } catch (SecurityException ignored) {
            return null;
        }

        String displayName = name == null || name.trim().isEmpty()
                ? numbers.isEmpty() ? getString(R.string.contacts_title) : numbers.get(0)
                : name.trim();
        ContactProfile profile = new ContactProfile(id, displayName, numbers, favorite);
        Uri uri = android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI,id);
        try (java.io.InputStream stream = ContactsContract.Contacts.openContactPhotoInputStream(getContentResolver(),uri)) {
            if (stream != null) profile.photo = android.graphics.BitmapFactory.decodeStream(stream);
        } catch (Exception ignored) {}
        try (Cursor cursor = getContentResolver().query(ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Email.ADDRESS},
                ContactsContract.CommonDataKinds.Email.CONTACT_ID+" = ?",new String[]{String.valueOf(id)},null)) {
            while(cursor!=null && cursor.moveToNext()) {
                String email=cursor.getString(0);
                if(email!=null && !email.isEmpty()) profile.emails.add(email);
            }
        } catch (RuntimeException ignored) {}
        try (Cursor cursor = getContentResolver().query(uri,new String[]{
                ContactsContract.Contacts.LOOKUP_KEY,ContactsContract.Contacts.SEND_TO_VOICEMAIL,
                ContactsContract.Contacts.CUSTOM_RINGTONE},null,null,null)) {
            if(cursor!=null && cursor.moveToFirst()) {
                profile.lookupKey=cursor.getString(0); profile.voicemail=cursor.getInt(1)!=0;
                profile.ringtone=cursor.getString(2);
            }
        } catch (RuntimeException ignored) {}
        if(ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)==PackageManager.PERMISSION_GRANTED) {
            try (Cursor cursor=getContentResolver().query(android.provider.CallLog.Calls.CONTENT_URI,
                    new String[]{android.provider.CallLog.Calls._ID,android.provider.CallLog.Calls.NUMBER,
                        android.provider.CallLog.Calls.TYPE,android.provider.CallLog.Calls.DATE,
                        android.provider.CallLog.Calls.DURATION},null,null,android.provider.CallLog.Calls.DATE+" DESC")) {
                while(cursor!=null && cursor.moveToNext() && profile.recentCalls.size()<5) {
                    String number=cursor.getString(1);
                    if(number==null)continue;
                    boolean match=false;
                    for(String saved:numbers) if(PhoneNumberUtils.compare(number,saved)){match=true;break;}
                    if(match)profile.recentCalls.add(new long[]{cursor.getLong(0),cursor.getInt(2),cursor.getLong(3),cursor.getLong(4)});
                }
            } catch(RuntimeException ignored) {}
        }
        try(Cursor cursor=getContentResolver().query(ContactsContract.RawContacts.CONTENT_URI,
                new String[]{ContactsContract.RawContacts.ACCOUNT_NAME},
                ContactsContract.RawContacts.CONTACT_ID+" = ? AND "+ContactsContract.RawContacts.DELETED+" = 0",
                new String[]{String.valueOf(id)},null)){
            if(cursor!=null&&cursor.moveToFirst())profile.accountName=cursor.getString(0);
        }catch(RuntimeException ignored){}
        return profile;
    }

    private void renderProfile(@NonNull ContactProfile profile) {
        binding.errorText.setVisibility(View.GONE);
        binding.profileContent.setVisibility(View.VISIBLE);
        binding.contactName.setText(profile.name);
        binding.contactInitial.setText(initialFor(profile.name));
        binding.numberCount.setText(
                profile.numbers.size() == 1
                        ? getString(R.string.contacts_profile_one_number)
                        : getString(R.string.contacts_profile_number_count, profile.numbers.size())
        );
        binding.favoriteButton.setText(
                profile.favorite
                        ? R.string.contacts_profile_remove_favorite
                        : R.string.contacts_profile_add_favorite
        );

        boolean hasNumbers = !profile.numbers.isEmpty();
        binding.profileHeaderFavorite.setContentDescription(getString(profile.favorite ?
                R.string.contacts_profile_remove_favorite : R.string.contacts_profile_add_favorite));
        binding.callButton.setEnabled(hasNumbers);
        binding.messageButton.setEnabled(hasNumbers);
        binding.profileVideoButton.setEnabled(hasNumbers);
        binding.profileEmailButton.setEnabled(!profile.emails.isEmpty());
        binding.profileHeaderTitle.setText(profile.name);
        binding.profilePhoto.setVisibility(profile.photo == null ? View.GONE : View.VISIBLE);
        binding.profilePhoto.setImageBitmap(profile.photo);
        binding.contactInitial.setVisibility(profile.photo == null ? View.VISIBLE : View.INVISIBLE);
        renderNumbers(profile.numbers);
        renderExtraSections(profile);
    }

    private void renderNumbers(@NonNull List<String> numbers) {
        binding.numbersContainer.removeAllViews();
        if (numbers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.contacts_profile_no_numbers);
            empty.setTextColor(ContextCompat.getColor(this, R.color.csp_text_secondary));
            empty.setTextSize(14f);
            binding.numbersContainer.addView(empty);
            return;
        }

        for (String number : numbers) {
            MaterialCardView card = new MaterialCardView(this);
            card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.csp_surface));
            card.setStrokeColor(ContextCompat.getColor(this, R.color.csp_outline));
            card.setStrokeWidth(dp(1));
            card.setRadius(dp(16));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(10), dp(10));

            TextView numberText = new TextView(this);
            numberText.setText(number);
            numberText.setTextColor(ContextCompat.getColor(this, R.color.csp_text_primary));
            numberText.setTextSize(16f);
            numberText.setMaxLines(1);
            row.addView(numberText, new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
            ));

            MaterialButton message = new MaterialButton(this);
            message.setText(R.string.contacts_profile_message);
            message.setMinWidth(0);
            message.setOnClickListener(view -> openMessage(number));
            row.addView(message, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            ));

            MaterialButton call = new MaterialButton(this);
            call.setText(R.string.contacts_profile_call);
            call.setMinWidth(0);
            call.setOnClickListener(view -> openDialer(number));
            LinearLayout.LayoutParams callParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            callParams.setMarginStart(dp(6));
            row.addView(call, callParams);

            card.addView(row);
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            cardParams.bottomMargin = dp(8);
            binding.numbersContainer.addView(card, cardParams);
        }
    }

    private Runnable pendingProfileWrite;
    private final ActivityResultLauncher<String> profileWritePermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action=pendingProfileWrite; pendingProfileWrite=null;
                if(granted && action!=null)action.run();
                else toast("Contacts write access is required.");
            });
    private final ActivityResultLauncher<Intent> ringtonePicker =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if(result.getResultCode()!=RESULT_OK || result.getData()==null)return;
                Uri uri=result.getData().getParcelableExtra(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
                ContentValues values=new ContentValues();
                if(uri==null)values.put(ContactsContract.Contacts.CUSTOM_RINGTONE,"");
                else values.put(ContactsContract.Contacts.CUSTOM_RINGTONE,uri.toString());
                withWrite(()->updateContactValues(values));
            });

    private void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_SHORT).show(); }
    private Uri contactUri() {
        return android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI,contactId);
    }
    private void launch(Intent intent,String failure) {
        try { startActivity(intent); } catch(RuntimeException e) { toast(failure); }
    }
    private void openSystemContact(boolean edit) {
        launch(new Intent(edit?Intent.ACTION_EDIT:Intent.ACTION_VIEW,contactUri()),
                "No compatible contacts app is available.");
    }
    private void withWrite(Runnable action) {
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.WRITE_CONTACTS)==PackageManager.PERMISSION_GRANTED)action.run();
        else {pendingProfileWrite=action;profileWritePermission.launch(Manifest.permission.WRITE_CONTACTS);}
    }
    private void updateContactValues(ContentValues values) {
        if(contactExecutor==null||contactExecutor.isShutdown())return;
        contactExecutor.execute(()->{
            boolean ok=false;
            try{ok=getContentResolver().update(contactUri(),values,null,null)>0;}catch(RuntimeException ignored){}
            boolean saved=ok;
            runOnUiThread(()->{if(binding==null)return; if(saved)loadContact();else toast("Contact update not supported by this account.");});
        });
    }
    private void sendEmail() {
        if(loadedProfile==null||loadedProfile.emails.isEmpty())return;
        String[] emails=loadedProfile.emails.toArray(new String[0]);
        if(emails.length==1)launch(new Intent(Intent.ACTION_SENDTO,Uri.fromParts("mailto",emails[0],null)),"No email app available.");
        else new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Choose email").setItems(emails,
                (d,i)->launch(new Intent(Intent.ACTION_SENDTO,Uri.fromParts("mailto",emails[i],null)),"No email app available.")).show();
    }
    private void openWhatsApp(String packageName) {
        withPrimaryNumber(number->{
            String e164=PhoneNumberUtils.formatNumberToE164(number,Locale.getDefault().getCountry());
            if(e164==null){toast("International phone number required.");return;}
            Intent intent=new Intent(Intent.ACTION_VIEW,Uri.parse("https://wa.me/"+e164.replace("+","")));
            intent.setPackage(packageName);
            launch(intent,"This WhatsApp app is not available.");
        });
    }
    private void chooseCallingSim() {
        withPrimaryNumber(number->{
            if(contactExecutor==null||contactExecutor.isShutdown())return;
            com.tridev.callsecurepro.telecom.SimCallingManager manager=new com.tridev.callsecurepro.telecom.SimCallingManager(this);
            contactExecutor.execute(()->{
                com.tridev.callsecurepro.telecom.SimCallingManager.LoadResult result=manager.loadOptions();
                runOnUiThread(()->{
                    if(binding==null)return;
                    List<com.tridev.callsecurepro.telecom.SimCallingManager.SimOption> options=result.getOptions();
                    if(!result.isPermissionGranted()||!result.isExactSimMappingSupported()||options.isEmpty()){
                        toast("Use Dialer SIM selection to enable SIM access.");openDialer(number);return;
                    }
                    String[] labels=new String[options.size()];
                    for(int i=0;i<labels.length;i++)labels[i]=options.get(i).getLabel();
                    new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Set calling SIM")
                        .setItems(labels,(d,i)->{
                            if(options.get(i).isSystemDefault())manager.clearSelectionForNumber(number);
                            else if(!manager.isEmergencyNumber(number))manager.rememberSelectionForNumber(number,options.get(i));
                            toast("Calling SIM preference updated.");
                        }).show();
                });
            });
        });
    }
    private void pickRingtone() {
        Intent intent=new Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER);
        intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE,android.media.RingtoneManager.TYPE_RINGTONE);
        intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT,true);
        intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT,true);
        if(loadedProfile!=null&&loadedProfile.ringtone!=null)
            intent.putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,Uri.parse(loadedProfile.ringtone));
        try{ringtonePicker.launch(intent);}catch(RuntimeException e){toast("Ringtone picker unavailable.");}
    }
    private void shareContact() {
        if(loadedProfile==null||loadedProfile.lookupKey==null){toast("Contact card is unavailable.");return;}
        Uri uri=Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI,loadedProfile.lookupKey);
        Intent intent=new Intent(Intent.ACTION_SEND).setType("text/x-vcard");
        intent.putExtra(Intent.EXTRA_STREAM,uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(android.content.ClipData.newRawUri("Contact",uri));
        launch(Intent.createChooser(intent,"Share contact"),"No sharing app available.");
    }
    private void pinContact() {
        if(loadedProfile==null)return;
        android.content.pm.ShortcutManager manager=getSystemService(android.content.pm.ShortcutManager.class);
        if(manager==null||!manager.isRequestPinShortcutSupported()){toast("Home screen shortcuts are not supported.");return;}
        Intent intent=new Intent(this,ContactProfileActivity.class).setAction(Intent.ACTION_VIEW);
        intent.putExtra(EXTRA_CONTACT_ID,contactId);
        android.content.pm.ShortcutInfo info=new android.content.pm.ShortcutInfo.Builder(this,"contact-"+contactId)
                .setShortLabel(loadedProfile.name).setIntent(intent)
                .setIcon(android.graphics.drawable.Icon.createWithResource(this,R.mipmap.ic_launcher)).build();
        try { manager.requestPinShortcut(info,null); } catch(RuntimeException e){toast("Unable to pin contact.");}
    }
    private void blockContact() {
        if(loadedProfile==null||loadedProfile.numbers.isEmpty())return;
        List<String> numbers=new ArrayList<>(loadedProfile.numbers);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Block numbers?")
                .setMessage("Block all saved numbers for this contact in CallSecurePro?")
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Block",(d,w)->{
                    if(contactExecutor==null||contactExecutor.isShutdown())return;
                    contactExecutor.execute(()->{
                        try{
                            com.tridev.callsecurepro.protection.ProtectionRepository repository=
                                    new com.tridev.callsecurepro.protection.ProtectionRepository(getApplicationContext());
                            for(String number:numbers)repository.setBlocked(number,true);
                            runOnUiThread(()->toast("Numbers blocked in CallSecurePro."));
                        }catch(RuntimeException e){runOnUiThread(()->toast("Unable to block numbers."));}
                    });
                }).show();
    }
    private void confirmDeleteContact() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle("Delete contact?")
            .setMessage("This removes the saved contact and may sync the deletion to its account.")
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Delete",(d,w)->withWrite(()->{
                if(contactExecutor==null||contactExecutor.isShutdown())return;
                contactExecutor.execute(()->{
                    boolean ok=false;
                    try{ok=getContentResolver().delete(contactUri(),null,null)>0;}catch(RuntimeException ignored){}
                    boolean deleted=ok;
                    runOnUiThread(()->{if(deleted)finish();else toast("Unable to delete contact from this account.");});
                });
            })).show();
    }
    private void openRecentCall(long id) {
        Intent intent=new Intent(this,com.tridev.callsecurepro.ui.calls.CallDetailActivity.class);
        intent.putExtra(com.tridev.callsecurepro.ui.calls.CallDetailActivity.EXTRA_CALL_LOG_ID,id);
        startActivity(intent);
    }
    private LinearLayout section(String title,int color) {
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        boolean dark=com.tridev.callsecurepro.theme.AppVisualThemeManager.isDarkBackground(this);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(dark?0xFF24374B:0xFFFFFFFF);bg.setCornerRadius(dp(14));bg.setStroke(dp(1),dark?0xFF45566A:0xFFD6DEE8);
        box.setBackground(bg);box.setClipToOutline(true);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(10);
        binding.profileSections.addView(box,params);
        TextView heading=new TextView(this);heading.setText(title);heading.setTextSize(14);heading.setTypeface(null,android.graphics.Typeface.BOLD);
        heading.setTextColor(dark?0xFFFFFFFF:0xFF173B61);heading.setBackgroundColor(dark?0xFF344F69:color);heading.setPadding(dp(12),dp(10),dp(12),dp(10));box.addView(heading);
        return box;
    }
    private void row(LinearLayout parent,String title,String detail,Runnable action,boolean danger) {
        boolean dark=com.tridev.callsecurepro.theme.AppVisualThemeManager.isDarkBackground(this);
        LinearLayout item=new LinearLayout(this);item.setGravity(Gravity.CENTER_VERTICAL);item.setMinimumHeight(dp(52));
        item.setPadding(dp(12),dp(8),dp(12),dp(8));
        LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);
        TextView name=new TextView(this);name.setText(title);name.setTextSize(14);
        name.setTextColor(danger?(dark?0xFFFFA8A0:0xFFB42318):dark?0xFFFFFFFF:0xFF172033);labels.addView(name);
        if(detail!=null&&!detail.isEmpty()){TextView sub=new TextView(this);sub.setText(detail);sub.setTextSize(12);sub.setTextColor(dark?0xFFDCEEFF:0xFF536174);labels.addView(sub);}
        item.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        if(action!=null){TextView arrow=new TextView(this);arrow.setText("›");arrow.setTextSize(23);arrow.setTextColor(0xFF6584A1);item.addView(arrow);item.setOnClickListener(v->action.run());}
        parent.addView(item,new LinearLayout.LayoutParams(-1,-2));
        View divider=new View(this);divider.setBackgroundColor(dark?0xFF45566A:0xFFE8EDF3);parent.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
    }
    private void showProfileMenu() {
        if(loadedProfile==null)return;
        android.widget.PopupMenu menu=new android.widget.PopupMenu(this,binding.profileMoreButton);
        menu.getMenu().add(0,1,0,"Edit contact");
        menu.getMenu().add(0,2,1,"Share contact");
        menu.getMenu().add(0,3,2,"Set calling SIM");
        menu.getMenu().add(0,4,3,"Block numbers");
        menu.getMenu().add(0,5,4,"Delete contact");
        menu.setOnMenuItemClickListener(item->{
            switch(item.getItemId()){
                case 1:openSystemContact(true);return true;
                case 2:shareContact();return true;
                case 3:chooseCallingSim();return true;
                case 4:blockContact();return true;
                case 5:confirmDeleteContact();return true;
                default:return false;
            }
        });menu.show();
    }
    private void renderExtraSections(ContactProfile profile) {
        binding.profileSections.removeAllViews();
        LinearLayout activity=section("Recent activity",0xFFEAF4FF);
        for(long[] entry:profile.recentCalls){
            String direction=entry[1]==android.provider.CallLog.Calls.INCOMING_TYPE?"Incoming call":entry[1]==android.provider.CallLog.Calls.OUTGOING_TYPE?"Outgoing call":"Missed / other call";
            String duration=(entry[3]/60)+"m "+(entry[3]%60)+"s";
            String time=android.text.format.DateFormat.getDateFormat(this).format(new java.util.Date(entry[2]))+" • "+android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(entry[2]));
            row(activity,direction+" · "+duration,time,()->openRecentCall(entry[0]),false);
        }
        if(profile.recentCalls.isEmpty())row(activity,"No available call activity","Call log access is needed for history.",null,false);
        row(activity,"Recent messages","Open in your SMS app",()->withPrimaryNumber(this::openMessage),false);
        LinearLayout apps=section("Connected apps",0xFFEAF8F4);
        row(apps,"WhatsApp","Open chat if installed",()->openWhatsApp("com.whatsapp"),false);
        row(apps,"WhatsApp Business","Open chat if installed",()->openWhatsApp("com.whatsapp.w4b"),false);
        LinearLayout settings=section("Contact settings",0xFFF2EEFF);
        row(settings,"Default number",profile.numbers.isEmpty()?"No phone number":profile.numbers.get(0)+" · Manage in Contacts",()->openSystemContact(true),false);
        row(settings,"Set calling SIM","Number-specific preference",this::chooseCallingSim,false);
        row(settings,"Contact ringtone",profile.ringtone==null?"Default ringtone":profile.ringtone.isEmpty()?"Silent":"Custom ringtone",this::pickRingtone,false);
        row(settings,"Reminders",profile.recentCalls.isEmpty()?"Available from a call detail":"Open recent call follow-up",profile.recentCalls.isEmpty()?null:()->openRecentCall(profile.recentCalls.get(0)[0]),false);
        row(settings,"Verify keys","Requires compatible encrypted messaging",null,false);
        row(settings,"Number lookup","Caller identity & risk",()->withPrimaryNumber(this::openLookup),false);
        LinearLayout manage=section("Manage contact",0xFFEAF4FF);
        row(manage,"Share contact","Export contact card",this::shareContact,false);
        row(manage,"Add to home screen","Contact shortcut",this::pinContact,false);
        row(manage,"Move to another account","Manage in system Contacts if supported",()->openSystemContact(true),false);
        com.google.android.material.materialswitch.MaterialSwitch voicemail=new com.google.android.material.materialswitch.MaterialSwitch(this);
        voicemail.setText("Send to voicemail");
        voicemail.setPadding(dp(12),dp(6),dp(12),dp(6));
        voicemail.setMinHeight(dp(52));
        voicemail.setTextColor(com.tridev.callsecurepro.theme.AppVisualThemeManager.isDarkBackground(this)?0xFFFFFFFF:0xFF172033);
        voicemail.setChecked(profile.voicemail);
        // The actual provider state remains authoritative until the write succeeds.
        voicemail.setOnClickListener(v->{
            voicemail.setChecked(profile.voicemail);
            withWrite(()->{
                ContentValues values=new ContentValues();
                values.put(ContactsContract.Contacts.SEND_TO_VOICEMAIL,profile.voicemail?0:1);
                updateContactValues(values);
            });
        });
        manage.addView(voicemail,new LinearLayout.LayoutParams(-1,-2));
        row(manage,"Block numbers","CallSecurePro protection",this::blockContact,true);
        row(manage,"Delete contact",null,this::confirmDeleteContact,true);
        LinearLayout source=section("Contact source",0xFFEAF4FF);
        row(source,"Contact account",profile.accountName==null?"Device contacts":profile.accountName,null,false);
    }

    private void requestFavoriteToggle() {
        ContactProfile profile = loadedProfile;
        if (profile == null) {
            return;
        }

        pendingFavoriteState = !profile.favorite;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CONTACTS)
                == PackageManager.PERMISSION_GRANTED) {
            updateFavorite(pendingFavoriteState);
        } else {
            writeContactsPermissionLauncher.launch(Manifest.permission.WRITE_CONTACTS);
        }
    }

    private void updateFavorite(boolean favorite) {
        if (contactExecutor == null || contactExecutor.isShutdown()) {
            return;
        }

        binding.favoriteButton.setEnabled(false);
        contactExecutor.execute(() -> {
            ContentValues values = new ContentValues();
            values.put(ContactsContract.RawContacts.STARRED, favorite ? 1 : 0);
            int changed;
            try {
                changed = getContentResolver().update(
                        ContactsContract.RawContacts.CONTENT_URI,
                        values,
                        ContactsContract.RawContacts.CONTACT_ID + " = ? AND "
                                + ContactsContract.RawContacts.DELETED + " = 0",
                        new String[]{String.valueOf(contactId)}
                );
            } catch (SecurityException exception) {
                changed = 0;
            }

            int finalChanged = changed;
            runOnUiThread(() -> {
                if (binding == null) {
                    return;
                }
                binding.favoriteButton.setEnabled(true);
                if (finalChanged <= 0) {
                    Toast.makeText(
                            this,
                            R.string.contacts_profile_update_failed,
                            Toast.LENGTH_SHORT
                    ).show();
                    return;
                }
                loadContact();
            });
        });
    }

    private void withPrimaryNumber(@NonNull NumberAction action) {
        ContactProfile profile = loadedProfile;
        if (profile == null || profile.numbers.isEmpty()) {
            return;
        }
        action.run(profile.numbers.get(0));
    }

    private void openDialer(@NonNull String number) {
        try {
            startActivity(new Intent(
                    Intent.ACTION_DIAL,
                    Uri.fromParts("tel", number, null)
            ));
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, R.string.contacts_dial_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void openMessage(@NonNull String number) {
        try {
            startActivity(new Intent(
                    Intent.ACTION_SENDTO,
                    Uri.fromParts("smsto", number, null)
            ));
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(this, R.string.contacts_dial_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void openLookup(@NonNull String number) {
        Intent intent = new Intent(this, NumberLookupActivity.class);
        intent.putExtra(NumberLookupActivity.EXTRA_NUMBER, number);
        startActivity(intent);
    }

    @NonNull
    private String initialFor(@NonNull String name) {
        String trimmed = name.trim();
        return trimmed.isEmpty()
                ? "#"
                : trimmed.substring(0, 1).toUpperCase(Locale.getDefault());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showLoading(boolean loading) {
        binding.loadingIndicator.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (loading) {
            binding.profileContent.setVisibility(View.GONE);
            binding.errorText.setVisibility(View.GONE);
        }
    }

    private void showError(int messageRes) {
        binding.loadingIndicator.setVisibility(View.GONE);
        binding.profileContent.setVisibility(View.GONE);
        binding.errorText.setVisibility(View.VISIBLE);
        binding.errorText.setText(messageRes);
    }

    @Override
    protected void onDestroy() {
        if (contactExecutor != null) {
            contactExecutor.shutdownNow();
            contactExecutor = null;
        }
        loadedProfile = null;
        binding = null;
        super.onDestroy();
    }

    private interface NumberAction {
        void run(@NonNull String number);
    }

    private static final class ContactProfile {
        private final long id;
        @NonNull
        private final String name;
        @NonNull
        private final List<String> numbers;
        private final boolean favorite;
        private final List<String> emails=new ArrayList<>();
        private final List<long[]> recentCalls=new ArrayList<>();
        private android.graphics.Bitmap photo;
        private String lookupKey, ringtone, accountName;
        private boolean voicemail;

        private ContactProfile(
                long id,
                @NonNull String name,
                @NonNull List<String> numbers,
                boolean favorite
        ) {
            this.id = id;
            this.name = name;
            this.numbers = numbers;
            this.favorite = favorite;
        }
    }
}
