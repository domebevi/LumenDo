package dev.odinportal.lumen.home.screens

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.ChoicePickerState
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.ui.SettingsPaneGroup
import dev.odinportal.lumen.home.ui.SettingsPanes
import dev.odinportal.lumen.home.ui.isFocusable
import dev.odinportal.lumen.home.ui.rememberTextEntry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Runs [action] every time the activity resumes (e.g. after returning from Android settings). */
@Composable
fun OnResume(action: () -> Unit) {
    val current = rememberUpdatedState(action)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) current.value()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Settings (user, 2026-12-29): the six categories always on the left, the chosen one's rows on the right. Up / Down move,
 * Left / Right change the focused row's value, A opens or selects, B goes back a step (page, category, out), LB / RB change
 * category, X shows the home and Y finds a setting. The rows are [settingsItems]', their places [SETTINGS_LAYOUT]'s.
 */
@Composable
fun SettingsScreen(controller: ShellController, entry: BackStackEntry) {
    // a kids' profile gets only the way out
    if (controller.profiles.activeKids != null) {
        KidsLockedSettings(controller, entry)
        return
    }
    val focus = rememberScreenFocus(entry)
    // (a page's row is built before the function that opens it)
    val openPage = remember { arrayOf<(SettingsGroup) -> Unit>({}) }
    val items = settingsItems(controller) { page -> openPage[0](page) }
    val categories = SettingsGroup.CATEGORIES

    // reopened, Settings goes back to the group and row it was on (Selene's lastGroup / lastKey)
    val reopen = remember { SettingsPlace.decode(controller.lastSettingsKey) }
    val startRow = entry.focusKey?.takeIf { SettingsGroup.fromKey(it) == null } ?: reopen?.row?.takeIf { entry.focusKey == null }
    var groupName by rememberSaveable {
        mutableStateOf(
            (
                SettingsGroup.fromKey(entry.focusKey)
                    ?: startRow?.let(::settingsGroupOf)
                    ?: reopen?.group?.category
                    ?: SettingsGroup.LOOK
                ).name,
        )
    }
    val group = SettingsGroup.entries.firstOrNull { it.name == groupName } ?: SettingsGroup.LOOK
    val rows = settingsRowsFor(group, items)
    val rowKeys = rows.filter { it.isFocusable }.map { it.key }
    var inRows by rememberSaveable { mutableStateOf(startRow != null) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = startRow?.let { key -> (rows.indexOfFirst { it.key == key } - 2).coerceAtLeast(0) } ?: 0,
    )
    val scope = rememberCoroutineScope()
    val latestRows by rememberUpdatedState(rows)
    // the row last focused in the chosen group: Right goes back to it (Selene's index, kept until the group changes)
    var lastRow by remember { mutableStateOf(startRow) }
    LaunchedEffect(focus.focusedKey) {
        val key = focus.focusedKey ?: return@LaunchedEffect
        val onCategory = SettingsGroup.fromKey(key)
        inRows = onCategory == null
        if (onCategory == null) lastRow = key
        controller.lastSettingsKey = SettingsPlace(group, key.takeIf { onCategory == null }).encode()
    }

    // the row focus still waiting for its rows: a newer move replaces it, never the other way round
    val rowFocusJob = remember { arrayOfNulls<Job>(1) }

    // the row a held Up / Down is on its way to (not composed yet): the next press counts on from it, not from the focus
    val pendingRow = remember { arrayOfNulls<String>(1) }

    /**
     * Focuses [key] now if it is composed, else once the rows are composed, scrolling to it first when it is off screen.
     * A [moved] row (Up / Down) off screen ticks now and scrolls by the rows it is past the edge, so a held press keeps
     * its pace instead of waiting for the scroll (QA 2026-12-07: held Up skipped rows and lost its sound).
     */
    fun focusRow(key: String, moved: Boolean = false) {
        rowFocusJob[0]?.cancel()
        pendingRow[0] = null
        if (focus.focus(key)) return
        if (moved) {
            val index = latestRows.indexOfFirst { it.key == key }
            if (index < 0) return
            controller.sounds.play(UiSound.MOVE)
            pendingRow[0] = key
            rowFocusJob[0] = scope.launch {
                val visible = listState.layoutInfo.visibleItemsInfo
                val first = visible.firstOrNull()?.index ?: 0
                val last = visible.lastOrNull()?.index ?: 0
                when {
                    index > last -> listState.scrollToItem(listState.firstVisibleItemIndex + (index - last), listState.firstVisibleItemScrollOffset)
                    index < first -> listState.scrollToItem(if (latestRows.getOrNull(index - 1) is SettingsItem.Header) index - 1 else index)
                }
                repeat(3) { attempt ->
                    withFrameNanos { }
                    if (focus.focus(key)) {
                        if (pendingRow[0] == key) pendingRow[0] = null
                        return@launch
                    }
                    // a jump past a screen (Up on the first row going round to the last) can stop short of the row, which
                    // left the focus on a row scrolled out above the list (user, 2026-12-07): go straight to it
                    if (attempt == 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                        listState.scrollToItem(if (latestRows.getOrNull(index - 1) is SettingsItem.Header) index - 1 else index)
                    }
                }
                if (pendingRow[0] == key) pendingRow[0] = null
            }
            return
        }
        rowFocusJob[0] = scope.launch {
            repeat(2) {
                withFrameNanos { }
                if (focus.focus(key)) return@launch
            }
            val index = latestRows.indexOfFirst { it.key == key }
            if (index < 0) return@launch
            // a section's first row comes in under its title, not with the title scrolled away (QA 2026-12-05)
            listState.scrollToItem(if (latestRows.getOrNull(index - 1) is SettingsItem.Header) index - 1 else index)
            withFrameNanos { }
            focus.focus(key)
        }
    }

    var rowsGeneration by remember { mutableIntStateOf(0) }
    // a choice's list, open over its value (Selene's ChoiceList): Up / Down, A picks, B closes without a change
    var picker by remember { mutableStateOf<ChoicePickerState?>(null) }
    val byKey = rows.associateBy { it.key }

    fun openChoice(item: SettingsItem.Choice) {
        if (item.slider || item.options.isEmpty()) return
        // its options are all in sight: A goes to the next one
        if (item.tiles != null) {
            item.onSelect(item.next())
            controller.sounds.play(UiSound.KEY)
            return
        }
        controller.sounds.play(UiSound.CONFIRM)
        picker = ChoicePickerState(item.key, item.options, item.selected)
    }

    fun pick(index: Int) {
        val open = picker ?: return
        picker = null
        controller.sounds.play(UiSound.KEY)
        if (index != open.current) (byKey[open.key] as? SettingsItem.Choice)?.onSelect?.invoke(index)
    }

    fun closePicker() {
        if (picker == null) return
        picker = null
        controller.sounds.play(UiSound.BACK)
    }

    // the focus moved off the choice (a tap elsewhere): its list closes
    LaunchedEffect(focus.focusedKey) {
        if (picker != null && picker?.key != focus.focusedKey) picker = null
    }

    fun selectGroup(next: SettingsGroup) {
        if (next.name == groupName) return
        groupName = next.name
        lastRow = null
        rowsGeneration++
        scope.launch { listState.scrollToItem(0) }
    }

    /** The focus into [next]'s rows: on [row], else the one it was last on, else the first. */
    fun enterGroup(next: SettingsGroup, row: String? = null) {
        selectGroup(next)
        val keys = settingsRowsFor(next, items).filter { it.isFocusable }.map { it.key }
        val target = (row ?: lastRow)?.takeIf { it in keys } ?: keys.firstOrNull() ?: return
        focusRow(target)
    }
    openPage[0] = { page -> enterGroup(page) }

    /** B: from a page to its row in the category, from a category's rows to the category; false on the categories. */
    fun goBack(): Boolean {
        val key = focus.focusedKey
        if (key == null || SettingsGroup.fromKey(key) != null) return false
        controller.sounds.play(UiSound.BACK)
        val parent = group.parent
        if (parent != null) enterGroup(parent, group.pageKey) else focus.focus(group.key)
        return true
    }

    /** LB / RB: the next category, round at the ends; the focus stays on the side it is on. */
    fun switchCategory(step: Int) {
        val next = categories[Math.floorMod(categories.indexOf(group.category) + step, categories.size)]
        controller.sounds.play(UiSound.MOVE)
        if (inRows) {
            enterGroup(next)
        } else {
            selectGroup(next)
            focus.focus(next.key)
        }
    }

    /** Left / Right on a row: its value goes a [step] along and stops at the ends; a row with no value stays as it is. */
    fun changeValue(item: SettingsItem?, step: Int, isRepeat: Boolean) {
        when (item) {
            is SettingsItem.Choice -> {
                // (held, only a number runs on)
                if (isRepeat && !item.slider) return
                val next = item.stepped(step) ?: return
                item.onSelect(next)
                controller.sounds.play(if (item.slider) UiSound.MOVE else UiSound.KEY)
            }
            is SettingsItem.Toggle -> {
                val on = step > 0
                if (isRepeat || item.checked == on) return
                item.onToggle(on)
                controller.sounds.play(UiSound.KEY)
            }
            is SettingsItem.Pictures -> if (item.move(step)) controller.sounds.play(UiSound.MOVE)
            else -> Unit
        }
    }

    // Selene's settings search, over the whole screen while it is open
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var settledQuery by remember { mutableStateOf("") }
    LaunchedEffect(query) {
        delay(SEARCH_SETTLE_MILLIS)
        settledQuery = query
    }
    val hits = remember(items, settledQuery) { findSettings(items, settledQuery) }
    var hit by remember { mutableIntStateOf(-1) }
    if (hit >= hits.size) hit = hits.lastIndex
    val searchField = rememberTextEntry(controller.onKeyboardToggled)
    val hitsRequester = remember { FocusRequester() }
    // the system keyboard comes up with the search
    LaunchedEffect(searching) {
        if (!searching) return@LaunchedEffect
        withFrameNanos { }
        searchField.open()
    }
    // a tap on the field takes it back from the matches
    LaunchedEffect(searchField.focused) { if (searchField.focused) hit = -1 }

    // where the search was opened from: closing it goes back there
    var searchedFrom by remember { mutableStateOf<String?>(null) }

    fun openSearch() {
        controller.sounds.play(UiSound.CONFIRM)
        searchedFrom = focus.focusedKey
        query = ""
        settledQuery = ""
        hit = -1
        searching = true
    }

    fun closeSearch() {
        searchField.hideKeyboard()
        searching = false
        focusRow(searchedFrom ?: group.category.key)
    }

    /** A found setting: its group opens with it focused. */
    fun openHit(index: Int) {
        val found = hits.getOrNull(index) ?: return
        controller.sounds.play(UiSound.CONFIRM)
        searching = false
        enterGroup(settingsGroupOf(found.key), found.key)
    }

    /** Down or the keyboard's search key: the keyboard goes away and the first match takes the focus. */
    fun enterHits() {
        searchField.hideKeyboard()
        if ((if (settledQuery == query) hits else findSettings(items, query)).isEmpty()) return
        settledQuery = query
        hit = 0
        hitsRequester.requestFocus()
        controller.sounds.play(UiSound.MOVE)
    }

    /**
     * The search's buttons: the field on the system keyboard, Down (or the keyboard's search key) into the matches, Up back
     * to the field, Start opens the first match. B hides the keyboard, then closes.
     */
    fun searchInput(action: InputAction): Boolean {
        val inHits = hit >= 0
        when (action) {
            InputAction.BACK -> if (inHits || !searchField.putKeyboardAway()) closeSearch()
            InputAction.MENU -> openHit(if (inHits) hit else 0)
            InputAction.CONFIRM -> if (inHits) openHit(hit) else searchField.open()
            InputAction.DOWN -> if (!inHits) enterHits()
            InputAction.UP -> if (inHits) {
                hit = -1
                searchField.open()
                controller.sounds.play(UiSound.MOVE)
            }
            InputAction.LEFT, InputAction.RIGHT -> if (inHits) {
                val next = hit + if (action == InputAction.RIGHT) 1 else -1
                if (next in hits.indices) {
                    hit = next
                    controller.sounds.play(UiSound.MOVE)
                }
            }
            else -> return false
        }
        return true
    }

    val latestRowKeys by rememberUpdatedState(rowKeys)
    val latestGroup by rememberUpdatedState(group)

    /** Where the focus goes when the row it was on is gone: its replacement (Clear's folder row), the first row, or the category. */
    fun focusCandidates(previous: String?, rowsFocused: Boolean): List<String> {
        val replacement = if (previous == "wallpapers_clear") SettingsKeys.WALLPAPERS_FOLDER else previous
        val keys = latestRowKeys
        return listOfNotNull(replacement?.takeIf { it in keys }) + (if (rowsFocused) keys.take(1) else emptyList()) + latestGroup.category.key
    }

    // Back before the screen on top had covered Settings (it was still sliding in): Settings was never rebuilt, so nothing
    // restores its focus, and when the leaving screen's focused element goes Android hands focus to the first row it finds.
    // The row left takes it back, scrolled to first when it's further down (2026-12-10).
    val shown = controller.navigator.current === entry
    val leftRow = remember { arrayOfNulls<String>(1) }
    LaunchedEffect(shown) {
        if (!shown) {
            leftRow[0] = entry.focusKey?.takeIf { SettingsGroup.fromKey(it) == null }
            return@LaunchedEffect
        }
        val key = leftRow[0] ?: return@LaunchedEffect
        leftRow[0] = null
        if (focus.focusedKey == key) return@LaunchedEffect
        if (focus.focus(key)) return@LaunchedEffect
        val index = latestRows.indexOfFirst { it.key == key }
        if (index < 0) return@LaunchedEffect
        listState.scrollToItem(if (latestRows.getOrNull(index - 1) is SettingsItem.Header) index - 1 else index)
        withFrameNanos { }
        focus.focus(key)
    }

    InitialFocus(focus, rowKeys) {
        focusCandidates(entry.focusKey?.takeIf { SettingsGroup.fromKey(it) == null } ?: startRow, inRows)
    }

    /**
     * A category's row took the focus. From Up / Down or a tap it is already the chosen one; otherwise Compose moved the
     * focus there itself (the focused row went, as Clear does) and it goes back to the rows.
     */
    fun onCategoryFocused(next: SettingsGroup) {
        if (next.name == groupName) return
        val previous = lastRow
        val rowsFocused = inRows
        scope.launch {
            withFrameNanos { }
            if (next.name != groupName && focus.focusedKey == next.key) focus.focusFirst(focusCandidates(previous, rowsFocused))
        }
    }

    ScreenInput(controller, entry) { action, isRepeat ->
        if (searching) return@ScreenInput searchInput(action)
        picker?.let { open ->
            when (action) {
                InputAction.UP, InputAction.DOWN -> if (open.move(if (action == InputAction.DOWN) 1 else -1)) controller.sounds.play(UiSound.MOVE)
                InputAction.CONFIRM -> pick(open.index)
                InputAction.BACK -> closePicker()
                else -> Unit
            }
            return@ScreenInput true
        }
        // a held move counts on from the row still on its way
        val heading = pendingRow[0]
        if (action in NAVIGATION || action == InputAction.BACK) {
            rowFocusJob[0]?.cancel()
            pendingRow[0] = null
        }
        val key = focus.focusedKey
        val category = SettingsGroup.fromKey(key)
        if (key == null && action in NAVIGATION) {
            return@ScreenInput focus.ensureFocus((if (inRows) rowKeys.take(1) else emptyList()) + group.category.key)
        }
        when (action) {
            InputAction.UP, InputAction.DOWN -> {
                val step = if (action == InputAction.DOWN) 1 else -1
                if (category != null) {
                    // the categories stop at their ends (user, 2026-12-07: only a category's own rows go round)
                    categories.getOrNull(categories.indexOf(category) + step)?.let { next ->
                        selectGroup(next)
                        focus.focus(next.key)
                    }
                } else {
                    val from = heading?.takeIf { it in rowKeys } ?: key
                    val at = rowKeys.indexOf(from) + step
                    // a category's rows go round: Down on the last comes back to the first, Up on the first to the last;
                    // a held press stops at the end, so it never races round past it
                    val target = rowKeys.getOrNull(at) ?: if (!isRepeat && rowKeys.isNotEmpty()) rowKeys[Math.floorMod(at, rowKeys.size)] else null
                    target?.let { focusRow(it, moved = true) }
                }
                true
            }
            InputAction.RIGHT, InputAction.LEFT -> {
                val step = if (action == InputAction.RIGHT) 1 else -1
                if (category == null) changeValue(byKey[heading ?: key], step, isRepeat) else if (step > 0) enterGroup(category)
                true
            }
            InputAction.CONFIRM -> {
                val row = byKey[key]
                when {
                    category != null -> {
                        controller.sounds.play(UiSound.CONFIRM)
                        enterGroup(category)
                        true
                    }
                    // A on a number does nothing (Left / Right move it); on a choice it opens the list
                    row is SettingsItem.Choice -> {
                        openChoice(row)
                        true
                    }
                    else -> focus.activateFocused()
                }
            }
            InputAction.BACK -> goBack()
            InputAction.PREV_TAB, InputAction.NEXT_TAB -> {
                switchCategory(if (action == InputAction.NEXT_TAB) 1 else -1)
                true
            }
            InputAction.ALT, InputAction.SEARCH -> {
                openSearch()
                true
            }
            // the home as it looks now; Settings opens where it was left
            InputAction.INFO, InputAction.MENU -> {
                controller.navigate(Destination.Home)
                true
            }
            else -> false
        }
    }
    ScreenHints(
        controller,
        entry,
        if (searching) {
            when {
                hit >= 0 -> HintSet(left = listOf(Hint(InputAction.BACK, "Close")), right = listOf(Hint(InputAction.CONFIRM, "Select")))
                searchField.keyboardUp -> HintSet(left = listOf(Hint(InputAction.BACK, "Hide keyboard")), right = listOf(Hint(InputAction.MENU, "Open first")))
                else -> HintSet(
                    left = listOf(Hint(InputAction.BACK, "Close")),
                    right = listOf(Hint(InputAction.MENU, "Open first"), Hint(InputAction.CONFIRM, "Keyboard")),
                )
            }
        } else {
            HintSet(
                left = listOf(Hint(InputAction.BACK, "Back"), Hint(InputAction.NEXT_TAB, "Category")),
                right = listOf(Hint(InputAction.ALT, "Search"), Hint(InputAction.INFO, "See the home"), Hint(InputAction.CONFIRM, if (inRows) "Select" else "Open")),
            )
        },
    )

    if (searching) {
        SettingsSearchView(
            query = query,
            onQueryChange = { typed ->
                query = typed.take(SEARCH_MAX_LENGTH)
                // typing on the system keyboard reaches Lumen only here: it counts as input
                controller.deps.idle.onInput()
            },
            settled = settledQuery,
            hits = hits,
            hit = hit,
            field = searchField,
            hitsRequester = hitsRequester,
            onSearch = ::enterHits,
            onTapHit = ::openHit,
        )
        return
    }
    SettingsPanes(
        title = "Settings",
        groups = categories.map { SettingsPaneGroup(it.key, it.label, it.icon) },
        chosenKey = group.category.key,
        inRows = inRows,
        focus = focus,
        onGroupFocused = { key -> SettingsGroup.fromKey(key)?.let(::onCategoryFocused) },
        // a tap opens the category, as A does
        onGroupActivated = { key -> SettingsGroup.fromKey(key)?.let { enterGroup(it) } },
        rowsTitle = group.label,
        rowsParent = group.parent?.label,
        items = rows,
        listState = listState,
        rowsGeneration = rowsGeneration,
        picker = picker,
        onOpenChoice = ::openChoice,
        onPick = ::pick,
        onClosePicker = ::closePicker,
    )
}

private const val SEARCH_SETTLE_MILLIS = 120L
private const val SEARCH_MAX_LENGTH = 30

private val NAVIGATION = setOf(InputAction.UP, InputAction.DOWN, InputAction.LEFT, InputAction.RIGHT, InputAction.CONFIRM)
