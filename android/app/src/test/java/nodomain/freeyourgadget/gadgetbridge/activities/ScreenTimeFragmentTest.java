package nodomain.freeyourgadget.gadgetbridge.activities;

import static android.app.usage.UsageEvents.Event.ACTIVITY_PAUSED;
import static android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AppOpsManager;
import android.app.Application;
import android.app.usage.UsageStatsManager;
import android.os.Process;
import android.view.View;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowUsageStatsManager;
import org.robolectric.shadows.ShadowListPopupWindow;
import org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, application = Application.class, qualifiers = "zh-rCN-w320dp-h640dp")
public class ScreenTimeFragmentTest {
    @Test
    public void showsThreeRecentPeriodsUntilExpandedAndClosesPreviousApp() {
        final ZoneId zone = ZoneId.systemDefault();
        final Instant now = Instant.now();
        final var date = now.atZone(zone).toLocalDate();
        final long today = date.atStartOfDay(zone).toInstant().toEpochMilli();
        final long tomorrow = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        // Keep all five samples inside the current day, even in a run just after midnight.
        assumeTrue(now.toEpochMilli() - today >= 15 * 60_000L && tomorrow - now.toEpochMilli() > 10_000);
        final long spacing = Math.min(3_600_000L, (now.toEpochMilli() - today) / 6);
        final long duration = Math.min(300_000L, spacing / 2);
        try (var controller = Robolectric.buildActivity(FragmentActivity.class).setup()) {
            final FragmentActivity activity = controller.get();
            final ScreenTimeFragment fragment = new ScreenTimeFragment();
            shadowOf(activity.getSystemService(AppOpsManager.class)).setMode(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), activity.getPackageName(),
                    AppOpsManager.MODE_ALLOWED);
            final ShadowUsageStatsManager usage = shadowOf(activity.getSystemService(UsageStatsManager.class));
            shadowOf(activity.getSystemService(InputMethodManager.class)).setInputMethodInfoList(List.of(
                    new InputMethodInfo("example.keyboard", "example.keyboard.Service", "Test keyboard",
                            "example.keyboard.Settings")));
            for (int index = 1; index <= 4; index++) {
                addPeriod(usage, "example.video", today + index * spacing, duration);
            }
            addPeriod(usage, "example.video", today + spacing / 3, 1_500);
            addPeriod(usage, "example.keyboard", "example.keyboard.TypingPopup", today + spacing / 2, duration);
            addPeriod(usage, "example.keyboard", "example.keyboard.Settings", today + 5 * spacing, 1_500);
            addPeriod(usage, "example.yesterday", today - 3_600_000L, 600_000L);
            activity.getSupportFragmentManager().beginTransaction()
                    .add(android.R.id.content, fragment).commitNow();

            final LinearLayout apps = fragment.requireView().findViewById(R.id.screen_time_app_list);
            assertEquals(2, apps.getChildCount());
            final LinearLayout first = (LinearLayout) apps.getChildAt(0);
            final LinearLayout second = (LinearLayout) apps.getChildAt(1);
            final LinearLayout firstRow = (LinearLayout) first.getChildAt(0);
            final LinearLayout firstDetails = (LinearLayout) first.getChildAt(1);
            final LinearLayout secondDetails = (LinearLayout) second.getChildAt(1);
            assertEquals(View.GONE, firstDetails.getVisibility());
            assertEquals(View.GONE, secondDetails.getVisibility());

            firstRow.performClick();
            assertEquals(View.VISIBLE, firstDetails.getVisibility());
            assertEquals(6, firstDetails.getChildCount());
            final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm").withZone(zone);
            assertTrue(((TextView) firstDetails.getChildAt(0)).getText().toString()
                    .startsWith(time.format(Instant.ofEpochMilli(today + 4 * spacing))));
            final View screen = fragment.requireView();
            final float density = screen.getResources().getDisplayMetrics().density;
            screen.measure(View.MeasureSpec.makeMeasureSpec(Math.round(320 * density), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Math.round(640 * density), View.MeasureSpec.EXACTLY));
            screen.layout(0, 0, screen.getMeasuredWidth(), screen.getMeasuredHeight());
            assertTrue(firstRow.getChildAt(0).getRight() <= firstRow.getChildAt(1).getLeft());
            assertTrue(firstRow.getChildAt(1).getRight() <= firstRow.getChildAt(2).getLeft());
            assertEquals(1, ((TextView) firstDetails.getChildAt(0)).getLineCount());
            final View showAll = firstDetails.getChildAt(3);
            assertTrue(showAll.isClickable());
            showAll.performClick();
            assertEquals(6, firstDetails.getChildCount());
            assertTrue(((TextView) firstDetails.getChildAt(3)).getText().toString()
                    .startsWith(time.format(Instant.ofEpochMilli(today + spacing))));
            final LinearLayout shortList = (LinearLayout) firstDetails.getChildAt(5);
            assertEquals(View.GONE, shortList.getVisibility());
            firstDetails.getChildAt(4).performClick();
            assertEquals(View.VISIBLE, shortList.getVisibility());
            assertEquals(1, shortList.getChildCount());
            final String shortStart = time.format(Instant.ofEpochMilli(today + spacing / 3));
            final String shortEnd = time.format(Instant.ofEpochMilli(today + spacing / 3 + 1_500));
            assertEquals(activity.getString(R.string.screen_time_period, shortStart, shortEnd,
                            activity.getString(R.string.screen_time_less_than_minute)),
                    ((TextView) shortList.getChildAt(0)).getText().toString());

            second.getChildAt(0).performClick();
            assertEquals(View.GONE, firstDetails.getVisibility());
            assertEquals(View.VISIBLE, secondDetails.getVisibility());
            final long keyboardStart = today + 5 * spacing;
            assertEquals(activity.getString(R.string.screen_time_period,
                            time.format(Instant.ofEpochMilli(keyboardStart)),
                            time.format(Instant.ofEpochMilli(keyboardStart + 1_500)),
                            activity.getString(R.string.screen_time_less_than_minute)),
                    ((TextView) secondDetails.getChildAt(0)).getText().toString());

            final ImageButton sort = screen.findViewById(R.id.screen_time_app_sort);
            assertEquals(activity.getString(R.string.screen_time_sort), sort.getContentDescription().toString());
            assertEquals("example.video", firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow firstMenu = ShadowListPopupWindow.getLatestListPopupWindow();
            assertEquals(0, firstMenu.getListView().getCheckedItemPosition());
            assertEquals("example.video", firstAppLabel(apps));
            firstMenu.dismiss();
            assertEquals("example.video", firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow chooseRecent = ShadowListPopupWindow.getLatestListPopupWindow();
            assertTrue(chooseRecent.performItemClick(1));
            assertEquals(activity.getString(R.string.screen_time_input_method_app, "example.keyboard"),
                    firstAppLabel(apps));
            sort.performClick();
            final ListPopupWindow chooseDuration = ShadowListPopupWindow.getLatestListPopupWindow();
            assertEquals(1, chooseDuration.getListView().getCheckedItemPosition());
            assertTrue(chooseDuration.performItemClick(0));
            assertEquals("example.video", firstAppLabel(apps));
        }
    }

    private String firstAppLabel(LinearLayout apps) {
        final LinearLayout group = (LinearLayout) apps.getChildAt(0);
        final LinearLayout row = (LinearLayout) group.getChildAt(0);
        return ((TextView) row.getChildAt(0)).getText().toString();
    }

    private void addPeriod(ShadowUsageStatsManager usage, String app, long start, long duration) {
        addPeriod(usage, app, "Main", start, duration);
    }

    private void addPeriod(ShadowUsageStatsManager usage, String app, String className, long start, long duration) {
        usage.addEvent(EventBuilder.buildEvent().setPackage(app).setClass(className)
                .setEventType(ACTIVITY_RESUMED).setTimeStamp(start).build());
        usage.addEvent(EventBuilder.buildEvent().setPackage(app).setClass(className)
                .setEventType(ACTIVITY_PAUSED).setTimeStamp(start + duration).build());
    }
}
