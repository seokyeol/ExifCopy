package net.eufy.exifcopy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ImageHelperUnitTest {

    @Test
    public void parseMediaImageDocumentId_validImageId_returnsNumericId() {
        assertEquals(Long.valueOf(12345L), ImageUriHelper.parseMediaImageDocumentId("image:12345"));
    }

    @Test
    public void parseMediaImageDocumentId_nonImageOrMalformed_returnsNull() {
        assertNull(ImageUriHelper.parseMediaImageDocumentId("video:12345"));
        assertNull(ImageUriHelper.parseMediaImageDocumentId("image:"));
        assertNull(ImageUriHelper.parseMediaImageDocumentId(":12345"));
        assertNull(ImageUriHelper.parseMediaImageDocumentId("image:abc"));
        assertNull(ImageUriHelper.parseMediaImageDocumentId(""));
        assertNull(ImageUriHelper.parseMediaImageDocumentId(null));
    }

    @Test
    public void buildSortOrderClause_newestFirst_ordersDescending() {
        String clause = ImagePickerDialogFragment.buildSortOrderClause(
                ImagePickerDialogFragment.SortOrder.NEWEST_FIRST);
        assertTrue(clause.contains("DESC"));
        assertTrue(clause.startsWith("date_modified DESC"));
    }

    @Test
    public void buildSortOrderClause_oldestFirst_ordersAscending() {
        String clause = ImagePickerDialogFragment.buildSortOrderClause(
                ImagePickerDialogFragment.SortOrder.OLDEST_FIRST);
        assertTrue(clause.startsWith("date_modified ASC"));
    }

    @Test
    public void buildSortOrderClause_nameAsc_ordersByDisplayName() {
        String clause = ImagePickerDialogFragment.buildSortOrderClause(
                ImagePickerDialogFragment.SortOrder.NAME_ASC);
        assertTrue(clause.startsWith("_display_name ASC"));
    }
}
