package nodomain.freeyourgadget.gadgetbridge.util;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import org.junit.Test;

import java.util.List;
import java.util.Map;

public class ScreenTimeSummaryTest {
    @Test
    public void visibleApplicationLabelsUsesLauncherLabelWithoutBroadPackageAccess() {
        final PackageManager packageManager = mock(PackageManager.class);
        final ResolveInfo resolveInfo = mock(ResolveInfo.class);
        resolveInfo.activityInfo = new ActivityInfo();
        resolveInfo.activityInfo.packageName = "com.example.visible";
        when(resolveInfo.loadLabel(packageManager)).thenReturn("Visible app");
        final Map<String, String> labels = ScreenTimeSummary.visibleApplicationLabels(
                packageManager, List.of(resolveInfo));

        assertEquals("Visible app", labels.get("com.example.visible"));
    }
}
