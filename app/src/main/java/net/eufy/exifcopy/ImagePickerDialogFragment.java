package net.eufy.exifcopy;

import android.app.Dialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OperationCanceledException;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Log;
import android.util.LruCache;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.PopupMenu;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.eufy.exifcopy.databinding.DialogImagePickerBinding;
import net.eufy.exifcopy.databinding.ItemImagePickerBinding;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen in-app gallery picker backed by MediaStore, sorted newest-first by default.
 * Provides an optional fallback action to open the system SAF file picker.
 */
public class ImagePickerDialogFragment extends DialogFragment {

    public static final String REQUEST_KEY = "image_picker_request";
    public static final String RESULT_URI = "result_uri";
    public static final String RESULT_IS_TARGET = "result_is_target";
    public static final String RESULT_OPEN_SYSTEM_PICKER = "result_open_system_picker";

    private static final String ARG_IS_TARGET = "arg_is_target";
    private static final String STATE_SORT_ORDER = "state_sort_order";
    private static final String STATE_SELECTED_ALBUM = "state_selected_album";
    private static final String TAG = "ImagePickerDialog";
    private static final int THUMBNAIL_SIZE_PX = 256;

    public enum SortOrder {
        NEWEST_FIRST,
        OLDEST_FIRST,
        NAME_ASC
    }

    static final class ImageItem {
        final long id;
        final Uri uri;
        final String displayName;
        final String bucketName;

        ImageItem(long id, Uri uri, String displayName, String bucketName) {
            this.id = id;
            this.uri = uri;
            this.displayName = displayName;
            this.bucketName = bucketName;
        }
    }

    private DialogImagePickerBinding binding;
    private boolean isTarget;
    private SortOrder currentSortOrder = SortOrder.NEWEST_FIRST;
    @Nullable
    private String selectedAlbum = null;

    private final List<ImageItem> allImages = new ArrayList<>();
    private final List<String> albumOptions = new ArrayList<>();
    private ImageGridAdapter adapter;
    private ExecutorService executorService;
    private Handler mainHandler;
    private LruCache<Long, Bitmap> thumbnailCache;
    private boolean suppressSpinnerCallback = false;

    public static ImagePickerDialogFragment newInstance(boolean isTarget) {
        ImagePickerDialogFragment fragment = new ImagePickerDialogFragment();
        Bundle args = new Bundle();
        args.putBoolean(ARG_IS_TARGET, isTarget);
        fragment.setArguments(args);
        return fragment;
    }

    /**
     * Returns the MediaStore {@code ORDER BY} clause for the given {@link SortOrder}.
     */
    @NonNull
    static String buildSortOrderClause(@NonNull SortOrder sortOrder) {
        switch (sortOrder) {
            case OLDEST_FIRST:
                return MediaStore.Images.Media.DATE_MODIFIED + " ASC, "
                        + MediaStore.Images.Media.DATE_ADDED + " ASC, "
                        + MediaStore.Images.Media._ID + " ASC";
            case NAME_ASC:
                return MediaStore.Images.Media.DISPLAY_NAME + " ASC, "
                        + MediaStore.Images.Media.DATE_MODIFIED + " DESC";
            case NEWEST_FIRST:
            default:
                return MediaStore.Images.Media.DATE_MODIFIED + " DESC, "
                        + MediaStore.Images.Media.DATE_ADDED + " DESC, "
                        + MediaStore.Images.Media._ID + " DESC";
        }
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(DialogFragment.STYLE_NORMAL, R.style.Theme_ExifCopy_NoActionBar);
        Bundle args = getArguments();
        isTarget = args != null && args.getBoolean(ARG_IS_TARGET, false);
        if (savedInstanceState != null) {
            String savedSort = savedInstanceState.getString(STATE_SORT_ORDER);
            if (savedSort != null) {
                try {
                    currentSortOrder = SortOrder.valueOf(savedSort);
                } catch (IllegalArgumentException ignored) {
                }
            }
            selectedAlbum = savedInstanceState.getString(STATE_SELECTED_ALBUM);
        }
        mainHandler = new Handler(Looper.getMainLooper());
        executorService = Executors.newFixedThreadPool(4);
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheSizeKb = Math.min(16 * 1024, Math.max(2 * 1024, maxKb / 8));
        thumbnailCache = new LruCache<Long, Bitmap>(cacheSizeKb) {
            @Override
            protected int sizeOf(@NonNull Long key, @NonNull Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        return dialog;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = DialogImagePickerBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.pickerTitle.setText(isTarget ? R.string.select_target : R.string.select_source);
        binding.pickerCloseButton.setOnClickListener(v -> dismiss());
        binding.pickerBrowseFilesButton.setOnClickListener(v -> {
            Bundle result = new Bundle();
            result.putBoolean(RESULT_IS_TARGET, isTarget);
            result.putBoolean(RESULT_OPEN_SYSTEM_PICKER, true);
            getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
            dismiss();
        });

        updateSortButtonText();
        binding.pickerSortButton.setOnClickListener(this::showSortMenu);

        int spanCount = getResources().getInteger(R.integer.picker_grid_span);
        binding.pickerRecyclerView.setLayoutManager(new GridLayoutManager(requireContext(), spanCount));
        adapter = new ImageGridAdapter();
        binding.pickerRecyclerView.setAdapter(adapter);

        binding.pickerAlbumSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                if (suppressSpinnerCallback) {
                    return;
                }
                selectedAlbum = position == 0 ? null : albumOptions.get(position);
                applyAlbumFilter();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        loadImages();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_SORT_ORDER, currentSortOrder.name());
        outState.putString(STATE_SELECTED_ALBUM, selectedAlbum);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null) {
            executorService.shutdownNow();
        }
        if (thumbnailCache != null) {
            thumbnailCache.evictAll();
        }
    }

    private void showSortMenu(@NonNull View anchor) {
        PopupMenu popup = new PopupMenu(requireContext(), anchor);
        popup.getMenu().add(Menu.NONE, 0, 0, R.string.picker_sort_newest);
        popup.getMenu().add(Menu.NONE, 1, 1, R.string.picker_sort_oldest);
        popup.getMenu().add(Menu.NONE, 2, 2, R.string.picker_sort_name);
        popup.setOnMenuItemClickListener(item -> {
            SortOrder nextOrder;
            switch (item.getItemId()) {
                case 1:
                    nextOrder = SortOrder.OLDEST_FIRST;
                    break;
                case 2:
                    nextOrder = SortOrder.NAME_ASC;
                    break;
                case 0:
                default:
                    nextOrder = SortOrder.NEWEST_FIRST;
                    break;
            }
            if (nextOrder != currentSortOrder) {
                currentSortOrder = nextOrder;
                updateSortButtonText();
                loadImages();
            }
            return true;
        });
        popup.show();
    }

    private void updateSortButtonText() {
        if (binding == null) {
            return;
        }
        switch (currentSortOrder) {
            case OLDEST_FIRST:
                binding.pickerSortButton.setText(R.string.picker_sort_oldest);
                break;
            case NAME_ASC:
                binding.pickerSortButton.setText(R.string.picker_sort_name);
                break;
            case NEWEST_FIRST:
            default:
                binding.pickerSortButton.setText(R.string.picker_sort_newest);
                break;
        }
    }

    private void loadImages() {
        if (binding == null) {
            return;
        }
        binding.pickerProgress.setVisibility(View.VISIBLE);
        binding.pickerEmptyText.setVisibility(View.GONE);

        final Context appContext = requireContext().getApplicationContext();
        final SortOrder sortOrderToLoad = currentSortOrder;

        executorService.execute(() -> {
            List<ImageItem> loaded = queryImages(appContext, sortOrderToLoad);
            mainHandler.post(() -> {
                if (!isAdded() || binding == null || sortOrderToLoad != currentSortOrder) {
                    return;
                }
                binding.pickerProgress.setVisibility(View.GONE);
                allImages.clear();
                allImages.addAll(loaded);
                rebuildAlbumSpinner();
                applyAlbumFilter();
            });
        });
    }

    @NonNull
    private List<ImageItem> queryImages(@NonNull Context context, @NonNull SortOrder sortOrder) {
        List<ImageItem> result = new ArrayList<>();
        String[] projection = new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        };
        String orderBy = buildSortOrderClause(sortOrder);
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                orderBy)) {
            if (cursor == null) {
                return result;
            }
            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID);
            int nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
            int bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME);

            while (cursor.moveToNext()) {
                long id = cursor.getLong(idCol);
                String name = nameCol >= 0 ? cursor.getString(nameCol) : null;
                String bucket = bucketCol >= 0 ? cursor.getString(bucketCol) : null;
                Uri uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                result.add(new ImageItem(
                        id,
                        uri,
                        !TextUtils.isEmpty(name) ? name : String.valueOf(id),
                        bucket != null ? bucket : ""
                ));
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed querying MediaStore images", e);
        }
        return result;
    }

    private void rebuildAlbumSpinner() {
        if (binding == null) {
            return;
        }
        Set<String> buckets = new LinkedHashSet<>();
        for (ImageItem item : allImages) {
            if (!TextUtils.isEmpty(item.bucketName)) {
                buckets.add(item.bucketName);
            }
        }
        List<String> sortedBuckets = new ArrayList<>(buckets);
        Collections.sort(sortedBuckets, String::compareToIgnoreCase);

        albumOptions.clear();
        albumOptions.add(getString(R.string.picker_all_albums));
        albumOptions.addAll(sortedBuckets);

        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(
                requireContext(),
                android.R.layout.simple_spinner_item,
                albumOptions
        );
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);

        suppressSpinnerCallback = true;
        binding.pickerAlbumSpinner.setAdapter(spinnerAdapter);
        int selectionIndex = 0;
        if (selectedAlbum != null) {
            int idx = albumOptions.indexOf(selectedAlbum);
            if (idx >= 0) {
                selectionIndex = idx;
            } else {
                selectedAlbum = null;
            }
        }
        binding.pickerAlbumSpinner.setSelection(selectionIndex, false);
        suppressSpinnerCallback = false;
    }

    private void applyAlbumFilter() {
        if (binding == null) {
            return;
        }
        List<ImageItem> filtered;
        if (selectedAlbum == null) {
            filtered = new ArrayList<>(allImages);
        } else {
            filtered = new ArrayList<>();
            for (ImageItem item : allImages) {
                if (selectedAlbum.equals(item.bucketName)) {
                    filtered.add(item);
                }
            }
        }
        adapter.submitList(filtered);
        binding.pickerEmptyText.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void onImageSelected(@NonNull ImageItem item) {
        Bundle result = new Bundle();
        result.putParcelable(RESULT_URI, item.uri);
        result.putBoolean(RESULT_IS_TARGET, isTarget);
        result.putBoolean(RESULT_OPEN_SYSTEM_PICKER, false);
        getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
        dismiss();
    }

    private final class ImageGridAdapter extends RecyclerView.Adapter<ImageViewHolder> {
        private final List<ImageItem> items = new ArrayList<>();

        void submitList(@NonNull List<ImageItem> newItems) {
            final List<ImageItem> oldItems = new ArrayList<>(items);
            DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override
                public int getOldListSize() {
                    return oldItems.size();
                }

                @Override
                public int getNewListSize() {
                    return newItems.size();
                }

                @Override
                public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
                    return oldItems.get(oldItemPosition).id == newItems.get(newItemPosition).id;
                }

                @Override
                public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
                    ImageItem oldItem = oldItems.get(oldItemPosition);
                    ImageItem newItem = newItems.get(newItemPosition);
                    return oldItem.id == newItem.id
                            && TextUtils.equals(oldItem.displayName, newItem.displayName);
                }
            });
            items.clear();
            items.addAll(newItems);
            diffResult.dispatchUpdatesTo(this);
        }

        @NonNull
        @Override
        public ImageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemImagePickerBinding itemBinding = ItemImagePickerBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ImageViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull ImageViewHolder holder, int position) {
            holder.bind(items.get(position));
        }

        @Override
        public void onViewRecycled(@NonNull ImageViewHolder holder) {
            holder.cancelPendingLoad();
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private final class ImageViewHolder extends RecyclerView.ViewHolder {
        private final ItemImagePickerBinding itemBinding;
        private long boundId = -1L;
        @Nullable
        private CancellationSignal cancellationSignal;

        ImageViewHolder(@NonNull ItemImagePickerBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }

        void bind(@NonNull ImageItem item) {
            cancelPendingLoad();
            boundId = item.id;
            itemBinding.itemName.setText(item.displayName);
            itemBinding.getRoot().setOnClickListener(v -> onImageSelected(item));

            Bitmap cached = thumbnailCache.get(item.id);
            if (cached != null && !cached.isRecycled()) {
                itemBinding.itemThumbnail.setImageBitmap(cached);
                return;
            }

            itemBinding.itemThumbnail.setImageDrawable(null);
            final long targetId = item.id;
            final Uri targetUri = item.uri;
            final CancellationSignal signal = new CancellationSignal();
            cancellationSignal = signal;
            final Context appContext = itemBinding.getRoot().getContext().getApplicationContext();

            executorService.execute(() -> {
                if (signal.isCanceled()) {
                    return;
                }
                Bitmap loaded = loadThumbnailBitmap(appContext, targetId, targetUri, signal);
                if (loaded != null) {
                    thumbnailCache.put(targetId, loaded);
                }
                if (signal.isCanceled()) {
                    return;
                }
                mainHandler.post(() -> {
                    if (boundId == targetId && !signal.isCanceled() && loaded != null) {
                        itemBinding.itemThumbnail.setImageBitmap(loaded);
                    }
                });
            });
        }

        void cancelPendingLoad() {
            if (cancellationSignal != null) {
                cancellationSignal.cancel();
                cancellationSignal = null;
            }
        }
    }

    @Nullable
    private static Bitmap loadThumbnailBitmap(
            @NonNull Context context,
            long id,
            @NonNull Uri uri,
            @NonNull CancellationSignal signal) {
        ContentResolver resolver = context.getContentResolver();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return resolver.loadThumbnail(
                        uri,
                        new Size(THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX),
                        signal
                );
            } else {
                return MediaStore.Images.Thumbnails.getThumbnail(
                        resolver,
                        id,
                        MediaStore.Images.Thumbnails.MINI_KIND,
                        null
                );
            }
        } catch (OperationCanceledException ignored) {
            return null;
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            Log.d(TAG, "Thumbnail load failed for " + uri, e);
            return null;
        }
    }
}
