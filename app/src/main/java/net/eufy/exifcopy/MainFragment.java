package net.eufy.exifcopy;

import static android.app.Activity.RESULT_OK;

import android.Manifest;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import net.eufy.exifcopy.databinding.FragmentMainBinding;

import java.io.IOException;
import java.io.InputStream;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainFragment extends Fragment {

    public enum ExifCopyResult {
        SUCCESS,
        FILE_NOT_SELECTED,
        READ_ONLY_URI,
        AWAITING_PERMISSION,
        IO_EXCEPTION
    }

    private static final class CopyExecutionResult {
        final ExifCopyResult status;
        @Nullable
        final IntentSender pendingIntentSender;
        final boolean requestLegacyWritePermission;

        CopyExecutionResult(@NonNull ExifCopyResult status) {
            this(status, null, false);
        }

        CopyExecutionResult(
                @NonNull ExifCopyResult status,
                @Nullable IntentSender pendingIntentSender,
                boolean requestLegacyWritePermission) {
            this.status = status;
            this.pendingIntentSender = pendingIntentSender;
            this.requestLegacyWritePermission = requestLegacyWritePermission;
        }
    }

    private static final String TAG = "ExifCopy";
    private static final String PICKER_TAG = "image_picker_dialog";
    private static final String PREFS_NAME = "ExifCopyPrefs";
    private static final String KEY_LAST_TARGET_URI = "last_target_uri";
    private static final String KEY_LAST_SOURCE_URI = "last_source_uri";
    private static final String KEY_LAST_SOURCE_FOLDER_URI = "last_source_folder_uri";
    private static final String STATE_TARGET_URI = "state_target_uri";
    private static final String STATE_SOURCE_URI = "state_source_uri";
    private static final String STATE_PENDING_PICK_TARGET = "state_pending_pick_target";

    private static final String[] EXIF_TAGS = {
        ExifInterface.TAG_APERTURE_VALUE,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DEVICE_SETTING_DESCRIPTION,
        ExifInterface.TAG_DIGITAL_ZOOM_RATIO,
        ExifInterface.TAG_DNG_VERSION,
        ExifInterface.TAG_EXIF_VERSION,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_EXPOSURE_INDEX,
        ExifInterface.TAG_EXPOSURE_MODE,
        ExifInterface.TAG_EXPOSURE_PROGRAM,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_FLASH,
        ExifInterface.TAG_FLASH_ENERGY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FOCAL_PLANE_RESOLUTION_UNIT,
        ExifInterface.TAG_FOCAL_PLANE_X_RESOLUTION,
        ExifInterface.TAG_FOCAL_PLANE_Y_RESOLUTION,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_GAIN_CONTROL,
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_DEST_BEARING,
        ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LONGITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_DIFFERENTIAL,
        ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_SATELLITES,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_STATUS,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_TRACK,
        ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_VERSION_ID,
        ExifInterface.TAG_IMAGE_DESCRIPTION,
        ExifInterface.TAG_IMAGE_UNIQUE_ID,
        ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_LIGHT_SOURCE,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MAKER_NOTE,
        ExifInterface.TAG_MAX_APERTURE_VALUE,
        ExifInterface.TAG_METERING_MODE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_OFFSET_TIME,
        ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
        ExifInterface.TAG_SCENE_CAPTURE_TYPE,
        ExifInterface.TAG_SCENE_TYPE,
        ExifInterface.TAG_SENSING_METHOD,
        ExifInterface.TAG_SHUTTER_SPEED_VALUE,
        ExifInterface.TAG_SUBJECT_AREA,
        ExifInterface.TAG_SUBJECT_DISTANCE,
        ExifInterface.TAG_SUBJECT_DISTANCE_RANGE,
        ExifInterface.TAG_SUBJECT_LOCATION,
        ExifInterface.TAG_SUBSEC_TIME,
        ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_WHITE_POINT,
        ExifInterface.TAG_Y_CB_CR_COEFFICIENTS,
        ExifInterface.TAG_Y_CB_CR_POSITIONING,
        ExifInterface.TAG_Y_CB_CR_SUB_SAMPLING
    };

    private FragmentMainBinding binding;

    private ActivityResultLauncher<Intent> startGalleryForTargetIntent;
    private ActivityResultLauncher<Intent> startGalleryForSourceIntent;
    private ActivityResultLauncher<Intent> startTreeForSourceIntent;
    private ActivityResultLauncher<String[]> requestReadPermissionsLauncher;
    private ActivityResultLauncher<String> requestWriteStoragePermissionLauncher;
    private ActivityResultLauncher<IntentSenderRequest> writeRequestLauncher;

    private Uri targetUri = null;
    private Uri sourceUri = null;
    private Uri lastTargetUri = null;
    private Uri lastSourceUri = null;
    private Uri lastSourceFolderUri = null;
    private boolean pendingPickIsTarget = true;
    private boolean askedMediaLocationThisSession = false;

    private boolean excludeOrientation = false;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (savedInstanceState != null) {
            targetUri = savedInstanceState.getParcelable(STATE_TARGET_URI);
            sourceUri = savedInstanceState.getParcelable(STATE_SOURCE_URI);
            pendingPickIsTarget = savedInstanceState.getBoolean(STATE_PENDING_PICK_TARGET, true);
        }

        startGalleryForTargetIntent = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            setSelectedTargetUri(uri);
                        }
                    }
                });

        startGalleryForSourceIntent = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            setSelectedSourceUri(uri);
                        }
                    }
                });

        startTreeForSourceIntent = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri treeUri = result.getData().getData();
                        if (treeUri != null) {
                            saveLastSourceFolderUri(treeUri);
                            try {
                                requireContext().getContentResolver().takePersistableUriPermission(
                                        treeUri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                );
                            } catch (SecurityException ignored) {
                            }
                            searchMatchingSourceInTree(treeUri);
                        }
                    }
                });

        requestReadPermissionsLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                permissions -> {
                    Context context = getContext();
                    if (context == null) {
                        return;
                    }
                    String readPerm = getReadImagesPermission(context);
                    Boolean granted = permissions.get(readPerm);
                    if (Boolean.TRUE.equals(granted)
                            || ContextCompat.checkSelfPermission(context, readPerm)
                            == PackageManager.PERMISSION_GRANTED) {
                        showInAppImagePicker(pendingPickIsTarget);
                    } else {
                        showSnackbar(getString(R.string.msg_storage_permission_fallback));
                        launchSystemFilePicker(pendingPickIsTarget);
                    }
                });

        requestWriteStoragePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (Boolean.TRUE.equals(granted)) {
                        runExifCopyAsync(false);
                    } else {
                        showSnackbar(getString(R.string.msg_write_permission_denied));
                    }
                });

        writeRequestLauncher = registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK) {
                        runExifCopyAsync(false);
                    } else {
                        showSnackbar(getString(R.string.msg_write_permission_denied));
                    }
                });

        getChildFragmentManager().setFragmentResultListener(
                ImagePickerDialogFragment.REQUEST_KEY,
                this,
                (requestKey, bundle) -> {
                    boolean isTarget = bundle.getBoolean(ImagePickerDialogFragment.RESULT_IS_TARGET, false);
                    boolean openSystemPicker = bundle.getBoolean(
                            ImagePickerDialogFragment.RESULT_OPEN_SYSTEM_PICKER, false);
                    if (openSystemPicker) {
                        launchSystemFilePicker(isTarget);
                        return;
                    }
                    Uri pickedUri = bundle.getParcelable(ImagePickerDialogFragment.RESULT_URI);
                    if (pickedUri != null) {
                        if (isTarget) {
                            setSelectedTargetUri(pickedUri);
                        } else {
                            setSelectedSourceUri(pickedUri);
                        }
                    }
                });
    }

    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater, ViewGroup container,
            Bundle savedInstanceState
    ) {
        binding = FragmentMainBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        updateTargetUriDisplay();
        updateSourceUriDisplay();

        binding.selectTargetButton.setOnClickListener(v -> beginImageSelection(true));
        binding.selectSourceButton.setOnClickListener(v -> beginImageSelection(false));

        binding.autoFindSourceButton.setOnClickListener(v -> {
            if (targetUri == null) {
                showSnackbar(getString(R.string.target_needs_selection));
                return;
            }
            String targetTs = getExifTimestamp(targetUri);
            if (targetTs == null) {
                showSnackbar(getString(R.string.target_no_timestamp));
                return;
            }

            Intent treeIntent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Uri lastFolder = getLastSourceFolderUri();
                if (lastFolder != null) {
                    treeIntent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, lastFolder);
                }
            }
            try {
                startTreeForSourceIntent.launch(treeIntent);
            } catch (Exception e) {
                Log.e(TAG, "Failed to launch folder picker", e);
            }
        });

        binding.executeButton.setOnClickListener(v -> {
            if (targetUri == null || sourceUri == null) {
                showSnackbar(getString(R.string.msg_file_not_selected));
                return;
            }
            runExifCopyAsync(true);
        });

        excludeOrientation = binding.excludeOrientationCheckbox.isChecked();
        binding.excludeOrientationCheckbox.setOnCheckedChangeListener((compoundButton, isChecked) -> {
            excludeOrientation = isChecked;
            if (excludeOrientation) {
                showSnackbar("Orientation tag will not be copied.");
            } else {
                showSnackbar("Orientation tag will be copied.");
            }
        });
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putParcelable(STATE_TARGET_URI, targetUri);
        outState.putParcelable(STATE_SOURCE_URI, sourceUri);
        outState.putBoolean(STATE_PENDING_PICK_TARGET, pendingPickIsTarget);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executorService.shutdown();
    }

    private void beginImageSelection(boolean isTarget) {
        pendingPickIsTarget = isTarget;
        Context context = requireContext();
        String readPerm = getReadImagesPermission(context);
        boolean hasRead = ContextCompat.checkSelfPermission(context, readPerm)
                == PackageManager.PERMISSION_GRANTED;
        boolean needsMediaLocation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && !askedMediaLocationThisSession
                && ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION)
                != PackageManager.PERMISSION_GRANTED;
        if (hasRead && !needsMediaLocation) {
            showInAppImagePicker(isTarget);
            return;
        }
        List<String> permissions = new ArrayList<>();
        if (!hasRead) {
            permissions.add(readPerm);
        }
        if (needsMediaLocation) {
            askedMediaLocationThisSession = true;
            permissions.add(Manifest.permission.ACCESS_MEDIA_LOCATION);
        }
        requestReadPermissionsLauncher.launch(permissions.toArray(new String[0]));
    }

    private void showInAppImagePicker(boolean isTarget) {
        if (getChildFragmentManager().findFragmentByTag(PICKER_TAG) != null) {
            return;
        }
        ImagePickerDialogFragment.newInstance(isTarget).show(getChildFragmentManager(), PICKER_TAG);
    }

    private void launchSystemFilePicker(boolean isTarget) {
        Uri initialUri = isTarget ? getLastTargetUri() : getLastSourceUri();
        try {
            if (isTarget) {
                startGalleryForTargetIntent.launch(createOpenImageIntent(initialUri));
            } else {
                startGalleryForSourceIntent.launch(createOpenImageIntent(initialUri));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch system file picker", e);
        }
    }

    @NonNull
    private static String getReadImagesPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= 33 && context.getApplicationInfo().targetSdkVersion >= 33) {
            return "android.permission.READ_MEDIA_IMAGES";
        }
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private void setSelectedTargetUri(@NonNull Uri uri) {
        targetUri = uri;
        saveLastTargetUri(uri);
        updateTargetUriDisplay();
    }

    private void setSelectedSourceUri(@NonNull Uri uri) {
        sourceUri = uri;
        saveLastSourceUri(uri);
        updateSourceUriDisplay();
    }

    private void updateTargetUriDisplay() {
        if (binding == null || targetUri == null) return;
        String name = getDisplayName(targetUri);
        String ts = getExifTimestamp(targetUri);
        if (ts != null) {
            binding.targetUriText.setText(name + "\n(Timestamp: " + ts + ")");
        } else {
            binding.targetUriText.setText(name);
        }
    }

    private void updateSourceUriDisplay() {
        if (binding == null || sourceUri == null) return;
        String name = getDisplayName(sourceUri);
        String ts = getExifTimestamp(sourceUri);
        if (ts != null) {
            binding.sourceUriText.setText(name + "\n(Timestamp: " + ts + ")");
        } else {
            binding.sourceUriText.setText(name);
        }
    }

    private void showSnackbar(String message) {
        View view = getView();
        if (view != null) {
            Snackbar.make(view, message, Snackbar.LENGTH_LONG).show();
        }
    }

    private Intent createOpenImageIntent(@Nullable Uri initialUri) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && initialUri != null) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri);
        }
        return intent;
    }

    private String getDisplayName(Uri uri) {
        if (uri == null) return "";
        Context context = getContext();
        if (context != null) {
            return ImageUriHelper.getDisplayName(context, uri);
        }
        return uri.getLastPathSegment() != null ? uri.getLastPathSegment() : uri.getPath();
    }

    private String getExifTimestamp(Uri uri) {
        Context context = getContext();
        if (context == null || uri == null) return null;
        Uri readableUri = ImageUriHelper.getReadableSourceUri(context, uri);
        try (InputStream ins = openSourceInputStream(context.getContentResolver(), readableUri, uri)) {
            if (ins == null) return null;
            ExifInterface exif = new ExifInterface(ins);
            String dtOriginal = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            if (isValidTimestamp(dtOriginal)) return dtOriginal.trim();

            String dt = exif.getAttribute(ExifInterface.TAG_DATETIME);
            if (isValidTimestamp(dt)) return dt.trim();

            String dtDigitized = exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED);
            if (isValidTimestamp(dtDigitized)) return dtDigitized.trim();
        } catch (Exception e) {
            Log.e(TAG, "Failed to read EXIF timestamp from " + uri, e);
        }
        return null;
    }

    private boolean isValidTimestamp(String ts) {
        return ts != null && !ts.trim().isEmpty() && !ts.startsWith("0000") && !ts.startsWith("    ");
    }

    private boolean isTimestampMatch(String t1, String t2) {
        if (t1 == null || t2 == null) return false;
        String clean1 = t1.trim();
        String clean2 = t2.trim();
        if (clean1.equals(clean2)) return true;

        String norm1 = clean1.replaceAll("[-/.]", ":");
        String norm2 = clean2.replaceAll("[-/.]", ":");
        if (norm1.equals(norm2)) return true;

        Long time1 = parseTimestampMillis(clean1);
        Long time2 = parseTimestampMillis(clean2);
        if (time1 != null && time2 != null) {
            return Math.abs(time1 - time2) <= 1000;
        }
        return false;
    }

    private Long parseTimestampMillis(String str) {
        String[] patterns = {
            "yyyy:MM:dd HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy:MM:dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss"
        };
        for (String pattern : patterns) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(pattern, Locale.US);
                Date date = sdf.parse(str);
                if (date != null) {
                    return date.getTime();
                }
            } catch (ParseException ignored) {
            }
        }
        return null;
    }

    private static class MatchedImageResult {
        final Uri uri;
        final String displayName;
        final String timestamp;

        MatchedImageResult(Uri uri, String displayName, String timestamp) {
            this.uri = uri;
            this.displayName = displayName;
            this.timestamp = timestamp;
        }
    }

    private static class ScanNode {
        final String docId;
        final int depth;

        ScanNode(String docId, int depth) {
            this.docId = docId;
            this.depth = depth;
        }
    }

    private void searchMatchingSourceInTree(Uri treeUri) {
        if (targetUri == null) {
            showSnackbar(getString(R.string.target_needs_selection));
            return;
        }

        String targetTimestamp = getExifTimestamp(targetUri);
        if (targetTimestamp == null) {
            showSnackbar(getString(R.string.target_no_timestamp));
            return;
        }

        if (binding != null) {
            binding.autoFindSourceButton.setEnabled(false);
            binding.selectSourceButton.setEnabled(false);
            binding.executeButton.setEnabled(false);
        }
        showSnackbar(getString(R.string.searching_timestamp, targetTimestamp));

        executorService.execute(() -> {
            List<MatchedImageResult> matches = scanTreeForTimestamp(treeUri, targetTimestamp);
            if (getActivity() == null) return;
            requireActivity().runOnUiThread(() -> {
                if (binding != null) {
                    binding.autoFindSourceButton.setEnabled(true);
                    binding.selectSourceButton.setEnabled(true);
                    binding.executeButton.setEnabled(true);
                }
                if (matches.isEmpty()) {
                    showSnackbar(getString(R.string.no_match_found, targetTimestamp));
                } else if (matches.size() == 1) {
                    MatchedImageResult singleMatch = matches.get(0);
                    setSourceImage(singleMatch);
                    showSnackbar(getString(R.string.match_found, singleMatch.displayName));
                } else {
                    showMultipleMatchesDialog(matches);
                }
            });
        });
    }

    private void setSourceImage(MatchedImageResult match) {
        sourceUri = match.uri;
        saveLastSourceUri(match.uri);
        updateSourceUriDisplay();
    }

    private void showMultipleMatchesDialog(List<MatchedImageResult> matches) {
        Context context = getContext();
        if (context == null) return;

        CharSequence[] items = new CharSequence[matches.size()];
        for (int i = 0; i < matches.size(); i++) {
            items[i] = matches.get(i).displayName;
        }

        new MaterialAlertDialogBuilder(context)
                .setTitle(getString(R.string.multiple_matches_title, matches.size()))
                .setItems(items, (dialog, which) -> {
                    MatchedImageResult selected = matches.get(which);
                    setSourceImage(selected);
                    showSnackbar(getString(R.string.match_found, selected.displayName));
                })
                .setNegativeButton(R.string.dialog_cancel, null)
                .show();
    }

    private List<MatchedImageResult> scanTreeForTimestamp(Uri treeUri, String targetTimestamp) {
        List<MatchedImageResult> matches = new ArrayList<>();
        Context context = getContext();
        if (context == null || treeUri == null) return matches;

        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Queue<ScanNode> queue = new LinkedList<>();
        queue.add(new ScanNode(rootDocId, 0));

        final int MAX_DEPTH = 3;
        final int MAX_MATCHES = 50;
        final String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };

        while (!queue.isEmpty() && !Thread.currentThread().isInterrupted() && matches.size() < MAX_MATCHES) {
            ScanNode current = queue.poll();
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, current.docId);

            try (Cursor cursor = context.getContentResolver().query(childrenUri, projection, null, null, null)) {
                if (cursor == null) continue;

                int idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                int nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);

                while (cursor.moveToNext() && !Thread.currentThread().isInterrupted() && matches.size() < MAX_MATCHES) {
                    String docId = cursor.getString(idCol);
                    String displayName = cursor.getString(nameCol);
                    String mimeType = cursor.getString(mimeCol);

                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                        if (current.depth < MAX_DEPTH) {
                            queue.add(new ScanNode(docId, current.depth + 1));
                        }
                    } else if (isImage(mimeType, displayName)) {
                        Uri childDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                        String candidateTimestamp = getCandidateTimestampMatchingTarget(childDocUri, targetTimestamp);
                        if (candidateTimestamp != null) {
                            matches.add(new MatchedImageResult(childDocUri, displayName, candidateTimestamp));
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Error querying directory children for " + current.docId, e);
            }
        }
        return matches;
    }

    private String getCandidateTimestampMatchingTarget(Uri uri, String targetTimestamp) {
        Context context = getContext();
        if (context == null || uri == null) return null;
        try (InputStream ins = context.getContentResolver().openInputStream(uri)) {
            if (ins == null) return null;
            ExifInterface exif = new ExifInterface(ins);
            String[] tags = {
                    ExifInterface.TAG_DATETIME_ORIGINAL,
                    ExifInterface.TAG_DATETIME_DIGITIZED,
                    ExifInterface.TAG_DATETIME
            };
            for (String tag : tags) {
                String val = exif.getAttribute(tag);
                if (isValidTimestamp(val) && isTimestampMatch(targetTimestamp, val)) {
                    return val.trim();
                }
            }
        } catch (Exception e) {
            // Ignore unreadable images and continue scanning
        }
        return null;
    }

    private boolean isImage(String mimeType, String displayName) {
        if (mimeType != null && mimeType.startsWith("image/")) {
            return true;
        }
        if (displayName != null) {
            String lower = displayName.toLowerCase(Locale.US);
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                    || lower.endsWith(".png") || lower.endsWith(".webp")
                    || lower.endsWith(".heic") || lower.endsWith(".dng")
                    || lower.endsWith(".cr2") || lower.endsWith(".nef")
                    || lower.endsWith(".arw") || lower.endsWith(".rw2");
        }
        return false;
    }

    private void runExifCopyAsync(boolean allowPermissionPrompt) {
        if (binding != null) {
            binding.executeButton.setEnabled(false);
        }
        if (allowPermissionPrompt) {
            showSnackbar("Copying Exif tags...");
        }

        executorService.execute(() -> {
            CopyExecutionResult result = copyExifFromSourceToTarget(allowPermissionPrompt);
            if (getActivity() == null) return;
            requireActivity().runOnUiThread(() -> {
                if (binding != null) {
                    binding.executeButton.setEnabled(true);
                }
                handleCopyExecutionResult(result);
            });
        });
    }

    private void handleCopyExecutionResult(@NonNull CopyExecutionResult result) {
        switch (result.status) {
            case SUCCESS:
                showSnackbar(getString(R.string.msg_exif_copied));
                break;
            case FILE_NOT_SELECTED:
                showSnackbar(getString(R.string.msg_file_not_selected));
                break;
            case READ_ONLY_URI:
                showSnackbar(getString(R.string.msg_read_only_uri));
                break;
            case AWAITING_PERMISSION:
                if (result.pendingIntentSender != null) {
                    writeRequestLauncher.launch(
                            new IntentSenderRequest.Builder(result.pendingIntentSender).build());
                } else if (result.requestLegacyWritePermission) {
                    requestWriteStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                }
                break;
            default:
                showSnackbar(getString(R.string.msg_copy_failed));
                break;
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.N)
    private CopyExecutionResult copyExifFromSourceToTarget(boolean allowPermissionPrompt) {
        if (targetUri == null || sourceUri == null) {
            return new CopyExecutionResult(ExifCopyResult.FILE_NOT_SELECTED);
        }

        Context context = getContext();
        if (context == null) {
            return new CopyExecutionResult(ExifCopyResult.IO_EXCEPTION);
        }

        ContentResolver resolver = context.getContentResolver();
        Uri readableSourceUri = ImageUriHelper.getReadableSourceUri(context, sourceUri);
        Uri resolvedMediaUri = ImageUriHelper.resolveToMediaStoreUri(context, targetUri);
        List<Uri> writeCandidates = buildWriteCandidates(context, targetUri, resolvedMediaUri);

        InputStream ins = null;
        ParcelFileDescriptor outFd = null;
        try {
            ins = openSourceInputStream(resolver, readableSourceUri, sourceUri);
            if (ins == null) {
                return new CopyExecutionResult(ExifCopyResult.IO_EXCEPTION);
            }
            ExifInterface originalExif = new ExifInterface(ins);

            SecurityException lastSecurityException = null;
            IOException lastIoException = null;
            boolean sawUnsupported = false;
            boolean anyCandidateOpened = false;

            for (Uri candidate : writeCandidates) {
                try {
                    outFd = resolver.openFileDescriptor(candidate, "rw");
                    if (outFd != null) {
                        anyCandidateOpened = true;
                        break;
                    }
                } catch (SecurityException se) {
                    lastSecurityException = se;
                } catch (UnsupportedOperationException | IllegalArgumentException e) {
                    sawUnsupported = true;
                    Log.d(TAG, "Cannot open rw for " + candidate, e);
                } catch (IOException ioe) {
                    lastIoException = ioe;
                    Log.d(TAG, "IOException opening rw for " + candidate, ioe);
                }
            }

            if (!anyCandidateOpened) {
                if (lastSecurityException != null && allowPermissionPrompt) {
                    CopyExecutionResult permissionResult = buildWritePermissionRequest(
                            context, resolver, resolvedMediaUri, lastSecurityException);
                    if (permissionResult != null) {
                        return permissionResult;
                    }
                }
                if (lastSecurityException != null || sawUnsupported) {
                    return new CopyExecutionResult(ExifCopyResult.READ_ONLY_URI);
                }
                if (lastIoException != null) {
                    throw lastIoException;
                }
                return new CopyExecutionResult(ExifCopyResult.READ_ONLY_URI);
            }

            ExifInterface newExif = new ExifInterface(outFd.getFileDescriptor());
            copyExifAttributes(originalExif, newExif);
            return new CopyExecutionResult(ExifCopyResult.SUCCESS);
        } catch (IOException e) {
            Log.e(TAG, "Failed to copy EXIF tags: " + e.getMessage(), e);
            return new CopyExecutionResult(ExifCopyResult.IO_EXCEPTION);
        } finally {
            if (ins != null) {
                try {
                    ins.close();
                } catch (IOException e) {
                    Log.d(TAG, e.getMessage(), e);
                }
            }
            if (outFd != null) {
                try {
                    outFd.close();
                } catch (IOException e) {
                    Log.d(TAG, e.getMessage(), e);
                }
            }
        }
    }

    @NonNull
    private static List<Uri> buildWriteCandidates(
            @NonNull Context context,
            @NonNull Uri originalTargetUri,
            @Nullable Uri resolvedMediaUri) {
        List<Uri> candidates = new ArrayList<>();
        if (DocumentsContractApi19.canWrite(context, originalTargetUri)) {
            candidates.add(originalTargetUri);
        }
        if (resolvedMediaUri != null && !candidates.contains(resolvedMediaUri)) {
            candidates.add(resolvedMediaUri);
        }
        if (!candidates.contains(originalTargetUri)) {
            candidates.add(originalTargetUri);
        }
        return candidates;
    }

    @Nullable
    private static InputStream openSourceInputStream(
            @NonNull ContentResolver resolver,
            @NonNull Uri preferredUri,
            @NonNull Uri fallbackUri) throws IOException {
        try {
            return resolver.openInputStream(preferredUri);
        } catch (SecurityException | UnsupportedOperationException e) {
            if (!preferredUri.equals(fallbackUri)) {
                return resolver.openInputStream(fallbackUri);
            }
            throw new IOException("Unable to open source image stream", e);
        }
    }

    @Nullable
    private static CopyExecutionResult buildWritePermissionRequest(
            @NonNull Context context,
            @NonNull ContentResolver resolver,
            @Nullable Uri resolvedMediaUri,
            @NonNull SecurityException securityException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && resolvedMediaUri != null
                && ImageUriHelper.isMediaStoreMediaUri(resolvedMediaUri)) {
            try {
                PendingIntent editPendingIntent = MediaStore.createWriteRequest(
                        resolver,
                        Collections.singletonList(resolvedMediaUri));
                return new CopyExecutionResult(
                        ExifCopyResult.AWAITING_PERMISSION,
                        editPendingIntent.getIntentSender(),
                        false);
            } catch (Exception e) {
                Log.w(TAG, "MediaStore.createWriteRequest failed for " + resolvedMediaUri, e);
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && securityException instanceof RecoverableSecurityException) {
            IntentSender intentSender = ((RecoverableSecurityException) securityException)
                    .getUserAction()
                    .getActionIntent()
                    .getIntentSender();
            return new CopyExecutionResult(
                    ExifCopyResult.AWAITING_PERMISSION,
                    intentSender,
                    false);
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            return new CopyExecutionResult(ExifCopyResult.AWAITING_PERMISSION, null, true);
        }

        return null;
    }

    private void copyExifAttributes(ExifInterface source, ExifInterface target) throws IOException {
        for (String tag : EXIF_TAGS) {
            copyExifAttribute(source, target, tag);
        }
        if (!excludeOrientation) {
            copyExifAttribute(source, target, ExifInterface.TAG_ORIENTATION);
        }
        target.saveAttributes();
    }

    private void copyExifAttribute(ExifInterface source, ExifInterface target, String tag) {
        String value = source.getAttribute(tag);
        if (value != null) {
            target.setAttribute(tag, value);
            Log.d(TAG, tag + ": " + value);
        }
    }

    private Uri getLastTargetUri() {
        if (lastTargetUri != null) {
            return lastTargetUri;
        }
        Context context = getContext();
        if (context != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String uriStr = prefs.getString(KEY_LAST_TARGET_URI, null);
            if (uriStr != null) {
                lastTargetUri = Uri.parse(uriStr);
            }
        }
        return lastTargetUri;
    }

    private Uri getLastSourceUri() {
        if (lastSourceUri != null) {
            return lastSourceUri;
        }
        Context context = getContext();
        if (context != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String uriStr = prefs.getString(KEY_LAST_SOURCE_URI, null);
            if (uriStr != null) {
                lastSourceUri = Uri.parse(uriStr);
            }
        }
        return lastSourceUri;
    }

    private Uri getLastSourceFolderUri() {
        if (lastSourceFolderUri != null) {
            return lastSourceFolderUri;
        }
        Context context = getContext();
        if (context != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String uriStr = prefs.getString(KEY_LAST_SOURCE_FOLDER_URI, null);
            if (uriStr != null) {
                lastSourceFolderUri = Uri.parse(uriStr);
            }
        }
        return lastSourceFolderUri;
    }

    private void saveLastTargetUri(Uri uri) {
        lastTargetUri = uri;
        Context context = getContext();
        if (context != null && uri != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_LAST_TARGET_URI, uri.toString()).apply();
        }
    }

    private void saveLastSourceUri(Uri uri) {
        lastSourceUri = uri;
        Context context = getContext();
        if (context != null && uri != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_LAST_SOURCE_URI, uri.toString()).apply();
        }
    }

    private void saveLastSourceFolderUri(Uri uri) {
        lastSourceFolderUri = uri;
        Context context = getContext();
        if (context != null && uri != null) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_LAST_SOURCE_FOLDER_URI, uri.toString()).apply();
        }
    }
}
