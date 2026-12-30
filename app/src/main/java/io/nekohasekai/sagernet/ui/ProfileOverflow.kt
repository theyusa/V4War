package io.nekohasekai.sagernet.ui

import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.core.view.children
import io.nekohasekai.sagernet.R

/** Keep the existing menu model, including dynamic protocol plugins and group permissions. */
internal fun View.profileOverflow(root: Menu, select: (MenuItem) -> Unit) {
    val stack = mutableListOf(root)
    fun showLevel() {
        if (!isAttachedToWindow) return
        val choices = stack.last().children.filter { it.isVisible }.map { item ->
            val destructive = item.groupId == R.id.group_menu_cleanup || when (item.itemId) {
                R.id.action_clear_test_results, R.id.action_clear_traffic_statistics,
                R.id.action_delete, R.id.action_route_delete,
                R.id.action_remove_duplicates, R.id.action_remove_invalid,
                R.id.action_remove_insecure, R.id.action_remove_unavailable -> true
                else -> false
            }
            val icon = when {
                destructive -> R.drawable.ic_action_delete
                item.itemId == R.id.action_go_to_running -> R.drawable.ic_baseline_play_arrow_24
                item.itemId == R.id.action_show_out_ip -> R.drawable.ic_test_ip_24
                item.itemId == R.id.action_show_speed -> R.drawable.ic_baseline_speed_24
                item.itemId == R.id.action_show_security -> R.drawable.ic_baseline_security_24
                item.itemId == R.id.action_show_core -> R.drawable.baseline_developer_board_24
                item.itemId == R.id.action_show_address -> R.drawable.ic_baseline_center_focus_weak_24
                item.itemId == R.id.action_show_compact_rows -> R.drawable.ic_baseline_format_align_left_24
                item.itemId == R.id.action_sort_country -> R.drawable.baseline_public_24
                item.itemId == R.id.route_duplicate -> R.drawable.ic_content_copy
                item.itemId == R.id.route_paste -> R.drawable.ic_action_note_add
                item.itemId == R.id.route_motion -> R.drawable.ic_baseline_play_arrow_24
                else -> R.drawable.ic_baseline_tune_24
            }
            AtlasChoice(item.title ?: "", icon, destructive = destructive, menuItem = item)
        }.sortedBy { it.destructive }.toMutableList()
        if (stack.size > 1) {
            choices.add(0, AtlasChoice(context.getString(R.string.navigation_back), R.drawable.baseline_arrow_back_24))
        }
        val rows = choices.mapIndexed { i, row ->
            val item = row.menuItem ?: return@mapIndexed row
            val previous = choices.getOrNull(i - 1)?.menuItem
            val divider = when (item.itemId) {
                R.id.action_update_subscription, R.id.action_sort, R.id.action_show_out_ip,
                R.id.profile_favorites, R.id.profile_favorite, R.id.nav_route, R.id.route_motion,
                R.id.action_route_share, R.id.action_new_direct,
                R.id.action_group_encrypted, R.id.action_group_configuration -> true
                R.id.action_test -> previous?.itemId != R.id.action_update_subscription
                else -> item.hasSubMenu() && item.itemId == Menu.NONE ||
                    previous?.groupId == R.id.group_sort_direction && item.groupId == R.id.group_sort_methods
            }
            row.copy(divider = divider || previous == null)
        }
        atlasOverflow(rows) { index ->
            val item = choices[index].menuItem
            val sub = item?.subMenu
            when {
                item == null -> stack.removeAt(stack.lastIndex)
                sub != null -> stack.add(sub)
                else -> {
                    select(item)
                    when (item.itemId) {
                        R.id.action_sort_ascending, R.id.action_sort_descending,
                        R.id.action_show_smart_connect, R.id.action_show_countries,
                        R.id.action_show_out_ip, R.id.action_show_speed,
                        R.id.action_show_security, R.id.action_show_core,
                        R.id.action_show_address, R.id.action_show_compact_rows -> Unit
                        else -> return@atlasOverflow
                    }
                }
            }
            showLevel()
        }
    }
    showLevel()
}
