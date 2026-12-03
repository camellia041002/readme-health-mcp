package nodomain.freeyourgadget.gadgetbridge.activities;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.ScreenTimeSummary;

import java.text.SimpleDateFormat;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** A first-class, local-only screen-time surface, separate from health metrics. */
public class ScreenTimeFragment extends Fragment {
    private static final int PREVIEW_PERIODS = 3;
    private static final long MINUTE_MILLIS = 60_000L;
    private static final String SORT_RECENT = "sortRecent";
    private static final Comparator<ScreenTimeSummary.AppTimeline> BY_DURATION = Comparator
            .comparingLong(ScreenTimeSummary.AppTimeline::millis).reversed()
            .thenComparing(ScreenTimeSummary.AppTimeline::label);
    private static final Comparator<ScreenTimeSummary.AppTimeline> BY_RECENT = Comparator
            .comparingLong(ScreenTimeSummary.AppTimeline::lastUsedMillis).reversed().thenComparing(BY_DURATION);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshAtMidnight = this::refreshToday;
    private LinearLayout appList;
    private TextView total;
    private TextView permission;
    private ImageButton sort;
    private List<ScreenTimeSummary.AppTimeline> apps = List.of();
    private boolean sortRecent;
    private Runnable collapseExpanded;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_screen_time, container, false);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        appList = view.findViewById(R.id.screen_time_app_list);
        total = view.findViewById(R.id.screen_time_detail_total);
        permission = view.findViewById(R.id.screen_time_permission_action);
        sort = view.findViewById(R.id.screen_time_app_sort);
        if (savedInstanceState != null) sortRecent = savedInstanceState.getBoolean(SORT_RECENT);
        sort.setOnClickListener(v -> showSortMenu());
        permission.setOnClickListener(v -> ScreenTimeSummary.openUsageAccessSettings(requireContext()));
    }

    @Override public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(SORT_RECENT, sortRecent);
    }

    @Override public void onResume() {
        super.onResume();
        refreshToday();
    }

    @Override public void onPause() {
        handler.removeCallbacks(refreshAtMidnight);
        super.onPause();
    }

    private void refreshToday() {
        refreshScreenTime();
        final ZonedDateTime now = ZonedDateTime.now();
        final long midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone())
                .toInstant().toEpochMilli();
        handler.postDelayed(refreshAtMidnight, Math.max(1, midnight - System.currentTimeMillis()));
    }

    void refreshScreenTime() {
        if (!ScreenTimeSummary.hasPermission(requireContext())) {
            total.setText(R.string.readme_permission_needed);
            permission.setVisibility(View.VISIBLE);
            apps = List.of();
            renderApps();
            return;
        }
        permission.setVisibility(View.GONE);
        final ScreenTimeSummary.Timeline result = ScreenTimeSummary.todayTimeline(requireContext());
        total.setText(formatDuration(result.totalMillis()));
        apps = result.apps();
        renderApps();
    }

    private void renderApps() {
        collapseExpanded = null;
        appList.removeAllViews();
        sort.setEnabled(!apps.isEmpty());
        ViewCompat.setStateDescription(sort, getString(
                sortRecent ? R.string.screen_time_sort_recent : R.string.screen_time_sort_duration));
        if (permission.getVisibility() == View.VISIBLE) return;
        if (apps.isEmpty()) {
            final TextView empty = new TextView(requireContext());
            empty.setText(R.string.screen_time_no_activity);
            empty.setTextColor(ContextCompat.getColor(requireContext(), R.color.heartbeat_dim));
            empty.setPadding(dp(16), dp(14), dp(16), dp(14));
            appList.addView(empty);
        }
        apps.stream().sorted(sortRecent ? BY_RECENT : BY_DURATION).forEach(this::addRow);
    }

    private void showSortMenu() {
        final ListPopupWindow menu = new ListPopupWindow(requireContext());
        menu.setAnchorView(sort);
        menu.setDropDownGravity(Gravity.END);
        menu.setContentWidth(dp(172));
        menu.setVerticalOffset(dp(4));
        menu.setModal(true);
        menu.setBackgroundDrawable(ContextCompat.getDrawable(requireContext(), R.drawable.readme_summary_card));
        menu.setAdapter(new ArrayAdapter<>(requireContext(), R.layout.item_screen_time_sort, List.of(
                getString(R.string.screen_time_sort_duration), getString(R.string.screen_time_sort_recent))));
        menu.setOnItemClickListener((parent, item, position, id) -> {
            menu.dismiss();
            final boolean recent = position == 1;
            if (recent != sortRecent) {
                sortRecent = recent;
                renderApps();
            }
        });
        menu.show();
        final ListView options = menu.getListView();
        if (options != null) {
            options.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
            options.setItemChecked(sortRecent ? 1 : 0, true);
            options.setDivider(null);
            options.setPadding(0, dp(6), 0, dp(6));
            options.setClipToPadding(true);
        }
    }

    private void addRow(ScreenTimeSummary.AppTimeline app) {
        final LinearLayout group = new LinearLayout(requireContext());
        group.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout row = new LinearLayout(requireContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        final TypedValue background = new TypedValue();
        if (requireContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true)) {
            row.setBackgroundResource(background.resourceId);
        }
        row.setFocusable(true);
        ViewCompat.setScreenReaderFocusable(row, true);

        final TextView name = new TextView(requireContext());
        name.setText(app.inputMethod() ? getString(R.string.screen_time_input_method_app, app.label()) : app.label());
        name.setTextColor(ContextCompat.getColor(requireContext(), R.color.heartbeat_charcoal));
        name.setTextSize(15);
        name.setPaddingRelative(0, 0, dp(8), 0);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        final TextView duration = new TextView(requireContext());
        duration.setText(formatDuration(app.millis()));
        duration.setTextColor(ContextCompat.getColor(requireContext(), R.color.heartbeat_dim));
        duration.setTextSize(14);
        duration.setGravity(Gravity.END);
        row.addView(duration);

        final ImageView arrow = new ImageView(requireContext());
        arrow.setImageResource(R.drawable.ic_readme_chevron_right);
        arrow.setColorFilter(ContextCompat.getColor(requireContext(), R.color.heartbeat_dim));
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(18), dp(18));
        arrowParams.setMarginStart(dp(8));
        row.addView(arrow, arrowParams);
        group.addView(row);

        final LinearLayout details = new LinearLayout(requireContext());
        details.setOrientation(LinearLayout.VERTICAL);
        details.setPadding(dp(24), 0, dp(24), dp(12));
        details.setVisibility(View.GONE);
        group.addView(details);
        ViewCompat.setStateDescription(row, getString(R.string.screen_time_periods_collapsed));
        final Runnable collapse = () -> {
            details.setVisibility(View.GONE);
            details.removeAllViews();
            arrow.setImageResource(R.drawable.ic_readme_chevron_right);
            ViewCompat.setStateDescription(row, getString(R.string.screen_time_periods_collapsed));
            collapseExpanded = null;
        };
        row.setOnClickListener(view -> {
            if (details.getVisibility() == View.VISIBLE) {
                collapse.run();
                return;
            }
            if (collapseExpanded != null) collapseExpanded.run();
            renderPeriods(details, app.periods(), PREVIEW_PERIODS);
            details.setVisibility(View.VISIBLE);
            arrow.setImageResource(R.drawable.ic_readme_chevron_down);
            ViewCompat.setStateDescription(row, getString(R.string.screen_time_periods_expanded));
            collapseExpanded = collapse;
        });
        appList.addView(group);
    }

    private void renderPeriods(LinearLayout details, List<ScreenTimeSummary.Period> periods, int limit) {
        details.removeAllViews();
        final List<ScreenTimeSummary.Period> longer = periods.stream()
                .filter(period -> period.millis() >= MINUTE_MILLIS).collect(Collectors.toList());
        final List<ScreenTimeSummary.Period> primary = longer.isEmpty() ? periods : longer;
        addPeriods(details, primary, limit);
        if (limit < primary.size()) {
            addPeriodAction(details, getString(R.string.screen_time_show_all_periods),
                    view -> renderPeriods(details, periods, primary.size()));
        }
        if (!longer.isEmpty() && longer.size() < periods.size()) {
            final List<ScreenTimeSummary.Period> shortPeriods = periods.stream()
                    .filter(period -> period.millis() < MINUTE_MILLIS).collect(Collectors.toList());
            final LinearLayout shortList = new LinearLayout(requireContext());
            shortList.setOrientation(LinearLayout.VERTICAL);
            shortList.setVisibility(View.GONE);
            final TextView toggle = addPeriodAction(details, getResources().getQuantityString(
                    R.plurals.screen_time_short_periods, shortPeriods.size(), shortPeriods.size()), view -> {
                final boolean expand = shortList.getVisibility() != View.VISIBLE;
                if (expand && shortList.getChildCount() == 0) addPeriods(shortList, shortPeriods, shortPeriods.size());
                shortList.setVisibility(expand ? View.VISIBLE : View.GONE);
                ViewCompat.setStateDescription(view, getString(expand
                        ? R.string.screen_time_periods_expanded : R.string.screen_time_periods_collapsed));
            });
            ViewCompat.setStateDescription(toggle, getString(R.string.screen_time_periods_collapsed));
            details.addView(shortList);
        }
    }

    private void addPeriods(LinearLayout details, List<ScreenTimeSummary.Period> periods, int limit) {
        final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
        final int shown = Math.min(limit, periods.size());
        for (int index = 0; index < shown; index++) {
            final ScreenTimeSummary.Period period = periods.get(periods.size() - 1 - index);
            final TextView line = new TextView(requireContext());
            line.setText(getString(R.string.screen_time_period,
                    time.format(new Date(period.startMillis())), time.format(new Date(period.endMillis())),
                    formatDuration(period.millis())));
            line.setTextColor(ContextCompat.getColor(requireContext(), R.color.heartbeat_dim));
            line.setTextSize(14);
            line.setPadding(0, dp(5), 0, dp(5));
            details.addView(line);
        }
    }

    private TextView addPeriodAction(LinearLayout details, String text, View.OnClickListener action) {
        final TextView link = new TextView(requireContext());
        link.setText(text);
        link.setTextColor(ContextCompat.getColor(requireContext(), R.color.accent));
        link.setTextSize(14);
        link.setMinHeight(dp(48));
        link.setGravity(Gravity.CENTER_VERTICAL);
        link.setFocusable(true);
        link.setOnClickListener(action);
        details.addView(link, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return link;
    }

    private String formatDuration(long millis) {
        if (millis > 0 && millis < MINUTE_MILLIS) return getString(R.string.screen_time_less_than_minute);
        final long minutes = millis / MINUTE_MILLIS;
        return minutes >= 60
                ? getString(R.string.screen_time_hours_minutes, minutes / 60, minutes % 60)
                : getString(R.string.screen_time_minutes, minutes);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
