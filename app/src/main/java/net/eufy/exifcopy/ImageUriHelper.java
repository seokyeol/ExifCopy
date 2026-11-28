package net.eufy.exifcopy;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Resolves image URIs from various pickers (SAF, Downloads, Gallery, MediaStore)
 * into readable/writable URIs and friendly display names.
 */
final class ImageUriHelper {

    private static final String TAG = "ImageUriHelper";
    private static final String AUTHORITY_MEDIA_DOCUMENTS = "com.android.providers.media.documents";
    private static final String AUTHORITY_DOWNLOADS_DOCUMENTS = "com.android.providers.downloads.documents";
    private static final String COLUMN_DATA = "_data";

    private ImageUriHelper() {
    }

    /**
     * Returns true if {@code uri} points to a MediaStore media item (excluding read-only Photo Picker URIs).
     */
    static boolean isMediaStoreMediaUri(@Nullable Uri uri) {
        if (uri == null) {
            return false;
        }
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || !MediaStore.AUTHORITY.equals(uri.getAuthority())) {
            return false;
        }
        String path = uri.getPath();
        return path == null || (!path.startsWith("/picker") && !path.startsWith("/picker_get_content"));
    }

    /**
     * Parses a MediaDocumentsProvider document ID like {@code "image:12345"} and returns the numeric ID.
     */
    @Nullable
    static Long parseMediaImageDocumentId(@Nullable String docId) {
        if (docId == null || docId.isEmpty()) {
            return null;
        }
        int colonIdx = docId.indexOf(':');
        if (colonIdx <= 0 || colonIdx >= docId.length() - 1) {
            return null;
        }
        String type = docId.substring(0, colonIdx);
        if (!"image".equals(type)) {
            return null;
        }
        try {
            return Long.parseLong(docId.substring(colonIdx + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Attempts to resolve an arbitrary image URI (e.g. SAF MediaDocuments, Downloads, Gallery, file://)
     * to a writable MediaStore image URI. Returns {@code null} if no MediaStore match can be found.
     */
    @Nullable
    static Uri resolveToMediaStoreUri(@NonNull Context context, @Nullable Uri uri) {
        if (uri == null) {
            return null;
        }
        if (isMediaStoreMediaUri(uri)) {
            return uri;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Uri mediaUri = MediaStore.getMediaUri(context, uri);
                if (isMediaStoreMediaUri(mediaUri)) {
                    return mediaUri;
                }
            } catch (Exception e) {
                Log.d(TAG, "MediaStore.getMediaUri failed for " + uri, e);
            }
        }

        if (DocumentsContract.isDocumentUri(context, uri)) {
            String authority = uri.getAuthority();
            String docId = DocumentsContract.getDocumentId(uri);
            if (AUTHORITY_MEDIA_DOCUMENTS.equals(authority)) {
                Long id = parseMediaImageDocumentId(docId);
                if (id != null) {
                    return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                }
            } else if (AUTHORITY_DOWNLOADS_DOCUMENTS.equals(authority) && docId != null) {
                if (docId.startsWith("raw:")) {
                    Uri byPath = findMediaStoreImageByPath(context, docId.substring(4));
                    if (byPath != null) {
                        return byPath;
                    }
                } else {
                    try {
                        long id = Long.parseLong(docId);
                        Uri downloadUri = ContentUris.withAppendedId(
                                Uri.parse("content://downloads/public_downloads"), id);
                        String path = queryColumnString(context, downloadUri, COLUMN_DATA);
                        if (!TextUtils.isEmpty(path)) {
                            Uri byPath = findMediaStoreImageByPath(context, path);
                            if (byPath != null) {
                                return byPath;
                            }
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        if (ContentResolver.SCHEME_FILE.equals(uri.getScheme())) {
            String path = uri.getPath();
            if (!TextUtils.isEmpty(path)) {
                return findMediaStoreImageByPath(context, path);
            }
        }

        if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            String path = queryColumnString(context, uri, COLUMN_DATA);
            if (!TextUtils.isEmpty(path)) {
                return findMediaStoreImageByPath(context, path);
            }
        }

        return null;
    }

    /**
     * Returns an unredacted readable URI for {@code sourceUri} when possible (preserving GPS tags on API 29+).
     */
    @NonNull
    static Uri getReadableSourceUri(@NonNull Context context, @NonNull Uri sourceUri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStoreMediaUri(sourceUri)) {
            try {
                return MediaStore.setRequireOriginal(sourceUri);
            } catch (UnsupportedOperationException | SecurityException e) {
                Log.d(TAG, "setRequireOriginal unavailable for " + sourceUri, e);
            }
        }
        return sourceUri;
    }

    /**
     * Returns a human-readable display name for {@code uri}.
     */
    @NonNull
    static String getDisplayName(@NonNull Context context, @NonNull Uri uri) {
        String name = queryColumnString(context, uri, OpenableColumns.DISPLAY_NAME);
        if (!TextUtils.isEmpty(name)) {
            return name;
        }
        name = DocumentsContractApi19.getName(context, uri);
        if (!TextUtils.isEmpty(name)) {
            return name;
        }
        String lastSegment = uri.getLastPathSegment();
        return !TextUtils.isEmpty(lastSegment) ? lastSegment : uri.toString();
    }

    @Nullable
    private static Uri findMediaStoreImageByPath(@NonNull Context context, @NonNull String filePath) {
        ContentResolver resolver = context.getContentResolver();
        String[] projection = new String[]{MediaStore.Images.Media._ID};
        String selection = COLUMN_DATA + " = ?";
        String[] selectionArgs = new String[]{filePath};
        try (Cursor cursor = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null)) {
            if (cursor != null && cursor.moveToFirst()) {
                long id = cursor.getLong(0);
                return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
            }
        } catch (Exception e) {
            Log.d(TAG, "Failed MediaStore lookup for path " + filePath, e);
        }
        return null;
    }

    @Nullable
    private static String queryColumnString(@NonNull Context context, @NonNull Uri uri, @NonNull String column) {
        try (Cursor cursor = context.getContentResolver().query(
                uri, new String[]{column}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getString(0);
            }
        } catch (Exception e) {
            Log.d(TAG, "Failed querying column " + column + " on " + uri, e);
        }
        return null;
    }
}
