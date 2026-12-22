/*
 * Copyright (C) 2017 Moez Bhatti <moez.bhatti@gmail.com>
 *
 * This file is part of QKSMS.
 *
 * QKSMS is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QKSMS is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QKSMS.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.feature.main

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.ActionBarDrawerToggle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProviders
import androidx.recyclerview.widget.ItemTouchHelper
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayoutMediator
import com.jakewharton.rxbinding2.view.clicks
import com.jakewharton.rxbinding2.widget.textChanges
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDisposable
import dagger.android.AndroidInjection
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.ExternalNavigator
import dev.octoshrimpy.quik.common.androidxcompat.drawerOpen
import dev.octoshrimpy.quik.common.base.QkThemedActivity
import dev.octoshrimpy.quik.common.util.extensions.autoScrollToStart
import dev.octoshrimpy.quik.common.util.extensions.dismissKeyboard
import dev.octoshrimpy.quik.common.util.extensions.resolveThemeColor
import dev.octoshrimpy.quik.common.util.extensions.scrapViews
import dev.octoshrimpy.quik.common.util.extensions.setBackgroundTint
import dev.octoshrimpy.quik.common.util.extensions.setTint
import dev.octoshrimpy.quik.common.util.extensions.setVisible
import dev.octoshrimpy.quik.common.widget.TextInputDialog
import dev.octoshrimpy.quik.feature.blocking.BlockingDialog
import dev.octoshrimpy.quik.databinding.MainActivityBinding
import dev.octoshrimpy.quik.databinding.MainPermissionHintBinding
import dev.octoshrimpy.quik.databinding.MainSyncingBinding
import dev.octoshrimpy.quik.feature.changelog.ChangelogDialog
import dev.octoshrimpy.quik.feature.conversations.ConversationItemTouchCallback
import dev.octoshrimpy.quik.feature.conversations.ConversationsAdapter
import dev.octoshrimpy.quik.feature.conversations.ConversationsPagerAdapter
import dev.octoshrimpy.quik.feature.conversations.StarredMessagesAdapter
import dev.octoshrimpy.quik.feature.conversations.Tab
import dev.octoshrimpy.quik.manager.ChangelogManager
import dev.octoshrimpy.quik.repository.SyncRepository
import io.reactivex.Observable
import dev.octoshrimpy.quik.util.CustomTabs
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.subjects.BehaviorSubject
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import javax.inject.Inject
import javax.inject.Provider

class MainActivity : QkThemedActivity(), MainView {

    @Inject lateinit var blockingDialog: BlockingDialog
    @Inject lateinit var disposables: CompositeDisposable
    @Inject lateinit var externalNavigator: ExternalNavigator
    @Inject lateinit var conversationsAdapter: ConversationsAdapter
    @Inject lateinit var drawerBadgesExperiment: DrawerBadgesExperiment
    @Inject lateinit var searchAdapter: SearchAdapter
    @Inject lateinit var itemTouchCallback: ConversationItemTouchCallback
    @Inject lateinit var conversationsAdapterProvider: Provider<ConversationsAdapter>
    @Inject lateinit var itemTouchCallbackProvider: Provider<ConversationItemTouchCallback>
    @Inject lateinit var starredMessagesAdapter: StarredMessagesAdapter
    @Inject lateinit var viewModelFactory: ViewModelProvider.Factory

    private lateinit var binding: MainActivityBinding
    private lateinit var snackbarBinding: MainPermissionHintBinding
    private lateinit var syncingBinding: MainSyncingBinding

    override val onNewIntentIntent: Subject<Intent> = PublishSubject.create()
    override val activityResumedIntent: Subject<Boolean> = PublishSubject.create()
    override val queryChangedIntent by lazy { binding.toolbarSearch.textChanges() }
    override val composeIntent by lazy { binding.compose.clicks() }
    override val drawerToggledIntent: Observable<Boolean> by lazy {
        binding.drawerLayout.drawerOpen(Gravity.START)
    }
    override val homeIntent: Subject<Unit> = PublishSubject.create()
    override val navigationIntent: Observable<NavItem> by lazy {
        Observable.merge(listOf(
                backPressedSubject,
                binding.drawer.inbox.clicks().map { NavItem.INBOX },
                binding.drawer.archived.clicks().map { NavItem.ARCHIVED },
                binding.drawer.trash.clicks().map { NavItem.TRASH },
                binding.drawer.backup.clicks().map { NavItem.BACKUP },
                binding.drawer.scheduled.clicks().map { NavItem.SCHEDULED },
                binding.drawer.blocking.clicks().map { NavItem.BLOCKING },
                binding.drawer.messageUtils.clicks().map { NavItem.MESSAGE_UTILS },
                binding.drawer.settings.clicks().map { NavItem.SETTINGS },
                binding.drawer.about.clicks().map { NavItem.ABOUT },
//                plus.clicks().map { NavItem.PLUS },
//                help.clicks().map { NavItem.HELP },
                binding.drawer.invite.clicks().map { NavItem.INVITE }))
    }
    override val optionsItemIntent: Subject<Int> = PublishSubject.create()
//    override val plusBannerIntent by lazy { plusBanner.clicks() }
    override val dismissRatingIntent by lazy { binding.drawer.rateDismiss.clicks() }
    override val rateIntent by lazy { binding.drawer.rateOkay.clicks() }
    // Tabs can now come and go at runtime, so selection/swipe events from every adapter are
    // funnelled through these subjects instead of merging a fixed list once. The selection one
    // replays its latest value, like the adapters' own BehaviorSubjects it stands in for.
    private val selectionSubject = BehaviorSubject.createDefault(emptyList<Long>())
    private val swipeSubject = PublishSubject.create<Pair<Long, Int>>()
    override val conversationsSelectedIntent: Observable<List<Long>> get() = selectionSubject
    override val confirmDeleteIntent: Subject<List<Long>> = PublishSubject.create()
    override val confirmArchiveIntent: Subject<List<Long>> = PublishSubject.create()
    override val renameConversationIntent: Subject<String> = PublishSubject.create()
    override val moveToIntent: Subject<String> = PublishSubject.create()
    override val deleteCustomTabIntent: Subject<String> = PublishSubject.create()
    override val swipeConversationIntent: Observable<Pair<Long, Int>> get() = swipeSubject
    override val changelogMoreIntent by lazy { changelogDialog.moreClicks }
    override val undoArchiveIntent: Subject<Unit> = PublishSubject.create()
    override val snackbarButtonIntent: Subject<Unit> = PublishSubject.create()

    // Message sorting: the Inbox page shows a ViewPager2 of category tabs instead of the flat
    // recyclerView above, which remains in use for Archived/Search. Each category tab gets its
    // own adapter/touch callback so selection and swipe state stay independent per tab; Starred
    // is a message list rather than a conversation list, so it has neither.
    private val tabPages = mutableListOf<ConversationsPagerAdapter.TabPage>()
    private val pageSubscriptions = mutableMapOf<String, CompositeDisposable>()
    private val conversationTabPages: List<ConversationsPagerAdapter.TabPage.Conversations>
        get() = tabPages.filterIsInstance<ConversationsPagerAdapter.TabPage.Conversations>()
    private val conversationsPagerAdapter by lazy { ConversationsPagerAdapter() }
    private val allConversationsAdapters: List<ConversationsAdapter>
        get() = listOf(conversationsAdapter) + conversationTabPages.map { it.conversationsAdapter }
    private var tabMediator: TabLayoutMediator? = null

    private fun createTabPage(tab: Tab): ConversationsPagerAdapter.TabPage =
        // Starred lists the starred messages themselves rather than the conversations
        // holding them, so it gets its own adapter and no swipe/selection behaviour.
        if (tab == Tab.STARRED) ConversationsPagerAdapter.TabPage.Starred(tab, starredMessagesAdapter)
        else ConversationsPagerAdapter.TabPage.Conversations(
            tab, conversationsAdapterProvider.get(), itemTouchCallbackProvider.get()
        ).also { page ->
            // No skip(1) here: the adapter's selection subject starts empty (no replayed initial
            // value), so skipping would swallow the user's first long-press in this tab
            pageSubscriptions[tab.id] = CompositeDisposable(
                page.conversationsAdapter.selectionChanges.subscribe(selectionSubject::onNext),
                page.touchCallback.swipes.subscribe(swipeSubject::onNext)
            )
        }

    /** Makes the pager/strip match [tabs], keeping the pages (and their selection) of tabs that remain */
    private fun applyTabs(tabs: List<Tab>) {
        val existing = tabPages.associateBy { it.tab }
        val updated = tabs.map { tab -> existing[tab] ?: createTabPage(tab) }
        existing.filterKeys { it !in tabs }.keys.forEach { pageSubscriptions.remove(it.id)?.dispose() }

        // Only a real addition jumps to the new tab; the first call (app launch) starts empty and
        // must leave the pager on its first tab, Personal
        val firstLoad = tabPages.isEmpty()
        val addedTab = !firstLoad && tabs.size > tabPages.size
        val selectedId = tabPages.getOrNull(binding.tabPager.currentItem)?.tab?.id
        tabPages.clear()
        tabPages.addAll(updated)
        conversationsPagerAdapter.setPages(updated)
        buildTabStrip()

        if (firstLoad) binding.tabPager.setCurrentItem(tabPages.indexOfFirst { it.tab == Tab.PERSONAL }.coerceAtLeast(0), false)
        else if (addedTab) binding.tabPager.setCurrentItem(tabPages.lastIndex, false)
        else if (selectedId != null && tabPages.any { it.tab.id == selectedId })
            // Reordering moves tabs around; stay on the one the user was looking at
            binding.tabPager.setCurrentItem(tabPages.indexOfFirst { it.tab.id == selectedId }, false)
        else if (binding.tabPager.currentItem > tabPages.lastIndex)
            binding.tabPager.setCurrentItem(tabPages.lastIndex, false)
    }

    private fun refreshTabsIfChanged() {
        val tabs = Tab.all(prefs.customTabs.get(), prefs.tabOrder.get())
        if (tabs.map { it.id } != tabPages.map { it.tab.id }) applyTabs(tabs)
    }

    private val viewModel by lazy {
        ViewModelProviders.of(this, viewModelFactory)[MainViewModel::class.java]
    }
    private val toggle by lazy {
        ActionBarDrawerToggle(
            this,
            binding.drawerLayout,
            binding.toolbar,
            R.string.main_drawer_open_cd,
            0
        )
    }
    private val itemTouchHelper by lazy { ItemTouchHelper(itemTouchCallback) }
    private val progressAnimator by lazy {
        ObjectAnimator.ofInt(syncingBinding.syncingProgress, "progress", 0, 0)
    }
    private val changelogDialog by lazy { ChangelogDialog(this) }
    private val backPressedSubject: Subject<NavItem> = PublishSubject.create()

    override fun onCreate(savedInstanceState: Bundle?) {
        AndroidInjection.inject(this)
        super.onCreate(savedInstanceState)
        binding = MainActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        viewModel.bindView(this)
        onNewIntentIntent.onNext(intent)

        snackbarBinding = MainPermissionHintBinding.bind(binding.snackbar.inflate()).also {
            it.snackbarButton.clicks()
                .autoDisposable(scope(Lifecycle.Event.ON_DESTROY))
                .subscribe(snackbarButtonIntent)
        }

        syncingBinding = MainSyncingBinding.bind(binding.syncing.inflate()).also {
            it.syncingProgress.progressTintList = ColorStateList.valueOf(theme.blockingFirst().theme)
            it.syncingProgress.indeterminateTintList = ColorStateList.valueOf(theme.blockingFirst().theme)
        }

        toggle.syncState()
        binding.toolbar.setNavigationOnClickListener {
            dismissKeyboard()
            homeIntent.onNext(Unit)
        }

        itemTouchCallback.adapter = conversationsAdapter
        conversationsAdapter.autoScrollToStart(binding.recyclerView)

        conversationsAdapter.selectionChanges.autoDisposable(scope()).subscribe(selectionSubject::onNext)
        itemTouchCallback.swipes.autoDisposable(scope()).subscribe(swipeSubject::onNext)

        binding.tabPager.adapter = conversationsPagerAdapter
        applyTabs(Tab.all(prefs.customTabs.get(), prefs.tabOrder.get()))
        binding.addTab.setTint(resolveThemeColor(android.R.attr.textColorSecondary))
        binding.addTab.clicks().autoDisposable(scope()).subscribe { showAddTabDialog() }

        // Don't allow clicks to pass through the drawer layout
        binding.drawer.root.clicks().autoDisposable(scope()).subscribe()

        // Set the theme color tint to the recyclerView, progressbar, and FAB
        theme
                .autoDisposable(scope())
                .subscribe { theme ->
                    // Set the color for the drawer icons
                    val states = arrayOf(
                            intArrayOf(android.R.attr.state_activated),
                            intArrayOf(-android.R.attr.state_activated))

                    ColorStateList(states, intArrayOf(theme.theme,
                        resolveThemeColor(android.R.attr.textColorSecondary)
                    ))
                        .let { tintList ->
                            binding.drawer.inboxIcon.imageTintList = tintList
                            binding.drawer.archivedIcon.imageTintList = tintList
                        }

                    // Miscellaneous views
                    listOf(binding.drawer.plusBadge1, binding.drawer.plusBadge2).forEach { badge ->
                        badge.setBackgroundTint(theme.theme)
                        badge.setTextColor(theme.textPrimary)
                    }
                    syncingBinding.syncingProgress.progressTintList = ColorStateList.valueOf(theme.theme)
                    syncingBinding.syncingProgress.indeterminateTintList = ColorStateList.valueOf(theme.theme)
                    binding.drawer.plusIcon.setTint(theme.theme)
                    binding.drawer.rateIcon.setTint(theme.theme)
                    binding.compose.setBackgroundTint(theme.theme)
                    binding.tabStrip.setSelectedTabIndicatorColor(theme.theme)
                    binding.tabStrip.setTabTextColors(
                        resolveThemeColor(android.R.attr.textColorSecondary), theme.theme
                    )

                    // Set the FAB compose icon color
                    binding.compose.setTint(theme.textPrimary)
                }
    }

    private var lastTabUnreadCounts: Map<Tab, Long> = emptyMap()

    private fun tabDisplayName(tab: Tab): String =
        tab.customName
            ?: prefs.tabTitle(tab.name).get().takeIf { it.isNotBlank() }
            ?: getString(requireNotNull(tab.titleRes))

    private fun buildTabStrip() {
        // Attaching again without detaching would leave the old mediator populating the same
        // strip alongside the new one
        tabMediator?.detach()
        tabMediator = TabLayoutMediator(binding.tabStrip, binding.tabPager) { tab, position ->
            tab.text = tabDisplayName(tabPages[position].tab)
        }.also { it.attach() }

        // TabLayout has no per-tab long-click API, so reach into its tab views directly to
        // let the user rename a tab by long-pressing it.
        val tabViews = binding.tabStrip.getChildAt(0) as? ViewGroup
        tabPages.forEachIndexed { index, page ->
            tabViews?.getChildAt(index)?.setOnLongClickListener {
                showTabMenu(page.tab)
                true
            }
        }
        updateTabBadges(lastTabUnreadCounts)
    }

    private fun customTabList() = CustomTabs.parse(prefs.customTabs.get())

    private fun showAddTabDialog() {
        if (customTabList().size >= CustomTabs.MAX_TABS) {
            Toast.makeText(this, getString(R.string.tab_limit_reached, CustomTabs.MAX_TABS), Toast.LENGTH_SHORT).show()
            return
        }

        TextInputDialog(this, getString(R.string.tab_rename_hint)) { name ->
            val tabs = customTabList()
            val updated = CustomTabs.add(tabs, CustomTabs.newId(), name)
            if (updated != tabs) {
                prefs.customTabs.set(CustomTabs.serialize(updated))
                refreshTabsIfChanged()
            }
        }.show()
    }

    private fun showTabMenu(tab: Tab) {
        val index = tabPages.indexOfFirst { it.tab == tab }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.tab_menu_rename) to { showRenameTabDialog(tab) }
        if (index > 0) actions += getString(R.string.tab_menu_move_left) to { moveTab(index, index - 1) }
        if (index in 0 until tabPages.lastIndex)
            actions += getString(R.string.tab_menu_move_right) to { moveTab(index, index + 1) }
        if (tab.isCustom) actions += getString(R.string.tab_menu_delete) to { showDeleteTabDialog(tab) }

        AlertDialog.Builder(this)
            .setTitle(tabDisplayName(tab))
            .setItems(actions.map { it.first as CharSequence }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    private fun moveTab(from: Int, to: Int) {
        val ids = tabPages.map { it.tab.id }.toMutableList()
        ids.add(to, ids.removeAt(from))
        prefs.tabOrder.set(ids.joinToString(","))
        refreshTabsIfChanged()
    }

    private fun showRenameTabDialog(tab: Tab) {
        if (tab.isCustom) {
            // Here the dialog's Delete button (which reports an empty name) deletes the tab
            TextInputDialog(this, getString(R.string.tab_rename_hint)) { newName ->
                if (newName.isBlank()) {
                    showDeleteTabDialog(tab)
                } else {
                    prefs.customTabs.set(CustomTabs.serialize(CustomTabs.rename(customTabList(), tab.id, newName)))
                    // The page's Tab identity is the id, so only the label needs refreshing
                    applyTabs(Tab.all(prefs.customTabs.get(), prefs.tabOrder.get()))
                }
            }
                .setText(tabDisplayName(tab))
                .show()
            return
        }

        TextInputDialog(this, getString(R.string.tab_rename_hint)) { newName ->
            prefs.tabTitle(tab.name).set(newName.trim())
            updateTabBadges(lastTabUnreadCounts)
        }
            .setText(tabDisplayName(tab))
            .show()
    }

    private fun showDeleteTabDialog(tab: Tab) {
        AlertDialog.Builder(this)
            .setTitle(R.string.tab_delete_title)
            .setMessage(getString(R.string.tab_delete_message, tabDisplayName(tab)))
            .setPositiveButton(R.string.button_delete) { _, _ -> deleteCustomTabIntent.onNext(tab.id) }
            .setNegativeButton(R.string.button_cancel, null)
            .show()
    }

    private fun updateTabBadges(unreadCounts: Map<Tab, Long>) {
        lastTabUnreadCounts = unreadCounts
        tabPages.forEachIndexed { index, page ->
            val count = unreadCounts[page.tab] ?: 0
            val label = tabDisplayName(page.tab)
            binding.tabStrip.getTabAt(index)?.text = if (count > 0) "$label ($count)" else label
        }
    }

    override fun onNewIntent(intent: Intent?) =
        intent?.let {
            super.onNewIntent(intent)
            it.run(onNewIntentIntent::onNext)
        } ?: Unit

    override fun render(state: MainState) {
        if (state.hasError) {
            finish()
            return
        }

        allConversationsAdapters.forEach { it.hasScheduledConversation = state.scheduledConversationIds }

        val addContact = when (state.page) {
            is Inbox -> state.page.addContact
            is Archived -> state.page.addContact
            else -> false
        }

        val markPinned = when (state.page) {
            is Inbox -> state.page.markPinned
            is Archived -> state.page.markPinned
            else -> true
        }

        val markRead = when (state.page) {
            is Inbox -> state.page.markRead
            is Archived -> state.page.markRead
            else -> true
        }

        val selectedConversations = when (state.page) {
            is Inbox -> state.page.selected
            is Archived -> state.page.selected
            else -> 0
        }

        binding.toolbarSearch.setVisible(state.page is Inbox &&
                state.page.selected == 0 ||
                state.page is Searching
        )
        binding.toolbarTitle.setVisible(binding.toolbarSearch.visibility != View.VISIBLE)

        val activeItemCount = when (state.page) {
            is Inbox -> tabPages.getOrNull(binding.tabPager.currentItem)?.adapter?.itemCount ?: 0
            is Archived -> conversationsAdapter.itemCount
            is Searching -> searchAdapter.itemCount
            else -> 0
        }

        binding.toolbar.menu.apply {
            findItem(R.id.select_all)?.isVisible =
                (activeItemCount > 1) && selectedConversations != 0
            findItem(R.id.archive)?.isVisible =
                state.page is Inbox && selectedConversations != 0
            findItem(R.id.unarchive)?.isVisible =
                state.page is Archived && selectedConversations != 0
            findItem(R.id.delete)?.isVisible = selectedConversations != 0
            findItem(R.id.add)?.isVisible = addContact && selectedConversations != 0
            findItem(R.id.pin)?.isVisible = markPinned && selectedConversations != 0
            findItem(R.id.unpin)?.isVisible = !markPinned && selectedConversations != 0
            findItem(R.id.read)?.isVisible = ( markRead && selectedConversations != 0 ) ||
                    selectedConversations > 1
            findItem(R.id.unread)?.isVisible = ( !markRead && selectedConversations != 0 ) ||
                    selectedConversations > 1
            findItem(R.id.block)?.isVisible = selectedConversations != 0
            findItem(R.id.rename)?.isVisible = selectedConversations == 1
            findItem(R.id.move_to)?.isVisible = state.page is Inbox && selectedConversations != 0
        }

        listOf(binding.drawer.plusBadge1, binding.drawer.plusBadge2).forEach { badge ->
            badge.isVisible = drawerBadgesExperiment.variant && !state.upgraded
        }
//        plus.isVisible = state.upgraded
        binding.drawer.plusBanner.isVisible = !state.upgraded
        binding.drawer.rateLayout.setVisible(state.showRating)

        binding.compose.setVisible(state.page is Inbox || state.page is Archived)
        conversationsAdapter.emptyView = binding.empty.takeIf { state.page is Archived }
        searchAdapter.emptyView = binding.empty.takeIf { state.page is Searching }

        when (state.page) {
            is Inbox -> {
                showBackButton(state.page.selected > 0)
                title = getString(R.string.main_title_selected, state.page.selected)
                refreshTabsIfChanged()
                binding.tabStrip.isVisible = true
                binding.addTab.isVisible = state.page.selected == 0
                binding.tabPager.isVisible = true
                binding.recyclerView.isVisible = false
                binding.empty.isVisible = false
                itemTouchHelper.attachToRecyclerView(null)
                tabPages.forEach { page ->
                    when (page) {
                        is ConversationsPagerAdapter.TabPage.Conversations ->
                            page.conversationsAdapter.updateData(state.tabData[page.tab])
                        is ConversationsPagerAdapter.TabPage.Starred ->
                            page.starredAdapter.updateData(state.starredMessages)
                    }
                }
                updateTabBadges(state.tabUnreadCounts)
            }

            is Searching -> {
                showBackButton(true)
                binding.tabStrip.isVisible = false
                binding.addTab.isVisible = false
                binding.tabPager.isVisible = false
                binding.recyclerView.isVisible = true
                if (binding.recyclerView.adapter !== searchAdapter) binding.recyclerView.adapter = searchAdapter
                searchAdapter.data = state.page.data ?: listOf()
                itemTouchHelper.attachToRecyclerView(null)
                binding.empty.setText(R.string.inbox_search_empty_text)
            }

            is Archived -> {
                showBackButton(state.page.selected > 0)
                title = when (state.page.selected != 0) {
                    true -> getString(R.string.main_title_selected, state.page.selected)
                    false -> getString(R.string.title_archived)
                }
                binding.tabStrip.isVisible = false
                binding.addTab.isVisible = false
                binding.tabPager.isVisible = false
                binding.recyclerView.isVisible = true
                if (binding.recyclerView.adapter !== conversationsAdapter)
                    binding.recyclerView.adapter = conversationsAdapter
                conversationsAdapter.updateData(state.page.data)
                itemTouchHelper.attachToRecyclerView(null)
                binding.empty.setText(R.string.archived_empty_text)
            }

            else -> {}
        }

        binding.drawer.inbox.isActivated = state.page is Inbox
        binding.drawer.archived.isActivated = state.page is Archived

        if (binding.drawerLayout.isDrawerOpen(GravityCompat.START) && !state.drawerOpen)
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        else if (!binding.drawerLayout.isDrawerVisible(GravityCompat.START) && state.drawerOpen)
            binding.drawerLayout.openDrawer(GravityCompat.START)

        when (state.syncing) {
            is SyncRepository.SyncProgress.Idle -> {
                syncingBinding.root.isVisible = false
                snackbarBinding.root.isVisible = (!state.defaultSms ||
                        !state.smsPermission ||
                        !state.contactPermission ||
                        !state.notificationPermission)
            }

            is SyncRepository.SyncProgress.Running -> {
                syncingBinding.root.isVisible = true
                syncingBinding.syncingProgress.max = state.syncing.max
                progressAnimator.apply {
                    setIntValues(syncingBinding.syncingProgress.progress, state.syncing.progress)
                }.start()
                syncingBinding.syncingProgress.isIndeterminate = state.syncing.indeterminate
                snackbarBinding.root.isVisible = false
            }

            is SyncRepository.SyncProgress.ParsingEmojis -> {
                syncingBinding.root.isVisible = true
                syncingBinding.syncingLabel.setText(getString(R.string.main_sync_emojis))
                syncingBinding.syncingProgress.max = state.syncing.max
                progressAnimator.apply {
                    setIntValues(syncingBinding.syncingProgress.progress, state.syncing.progress)
                }.start()
                syncingBinding.syncingProgress.isIndeterminate = state.syncing.indeterminate
                snackbarBinding.root.isVisible = false
            }
        }

        when {
            !state.defaultSms -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_default_sms_title)
                snackbarBinding.snackbarMessage.setText(R.string.main_default_sms_message)
                snackbarBinding.snackbarButton.setText(R.string.main_default_sms_change)
            }

            !state.smsPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_sms)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }

            !state.contactPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_contacts)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }

            !state.notificationPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_notifications)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }
        }
    }

    override fun onResume() =
        super.onResume().also { activityResumedIntent.onNext(true) }

    override fun onPause() =
        super.onPause().also { activityResumedIntent.onNext(false) }

    override fun onDestroy() =
        super.onDestroy().also { disposables.dispose() }

    override fun showBackButton(show: Boolean) =
        toggle.let {
            it.onDrawerSlide(binding.drawer.root, if (show) 1f else 0f)
            it.drawerArrowDrawable.color = when (show) {
                true -> resolveThemeColor(android.R.attr.textColorSecondary)
                false -> resolveThemeColor(android.R.attr.textColorPrimary)
            }
        }

    override fun requestDefaultSms() =
        externalNavigator.showDefaultSmsDialog(this)

    override fun requestPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            permissions += Manifest.permission.POST_NOTIFICATIONS

        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), 0)
    }

    override fun clearSearch() {
        dismissKeyboard()
        binding.toolbarSearch.text = null
    }

    override fun clearSelection() = allConversationsAdapters.forEach { it.clearSelection() }

    override fun toggleSelectAll() {
        if (!binding.tabPager.isVisible) {
            conversationsAdapter.toggleSelectAll()
            return
        }

        when (val page = tabPages.getOrNull(binding.tabPager.currentItem)) {
            is ConversationsPagerAdapter.TabPage.Conversations -> page.conversationsAdapter.toggleSelectAll()
            // Starred lists messages and has no selection mode of its own
            is ConversationsPagerAdapter.TabPage.Starred -> Unit
            null -> conversationsAdapter.toggleSelectAll()
        }
    }

    override fun themeChanged() = binding.recyclerView.scrapViews()

    override fun showBlockingDialog(conversations: List<Long>, block: Boolean) {
        blockingDialog.show(this, conversations, block)
    }

    override fun showDeleteDialog(conversations: List<Long>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_delete_title)
            .setMessage(
                resources.getQuantityString(
                    R.plurals.dialog_delete_message,
                    conversations.size,
                    conversations.size
                )
            )
            .setPositiveButton(R.string.button_delete) { _, _ -> confirmDeleteIntent.onNext(conversations) }
            .setNegativeButton(R.string.button_cancel, null)
            .show()
    }

    override fun showArchiveDialog(conversations: List<Long>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_archive_title)
            .setMessage(
                resources.getQuantityString(
                    R.plurals.dialog_archive_message,
                    conversations.size,
                    conversations.size
                )
            )
            .setPositiveButton(R.string.button_archive) { _, _ -> confirmArchiveIntent.onNext(conversations) }
            .setNegativeButton(R.string.button_cancel, null)
            .show()
    }

    override fun showMoveToDialog(conversations: List<Long>) {
        // The three sortable built-in tabs (shown under their current names), then custom tabs.
        // Starred is a message flag rather than a category, so it isn't a destination.
        val destinations = listOf(Tab.PERSONAL, Tab.TRANSACTIONS, Tab.PROMOTIONS) +
                Tab.all(prefs.customTabs.get(), prefs.tabOrder.get()).filter { it.isCustom }
        val labels: Array<CharSequence> = destinations.map { tabDisplayName(it) as CharSequence }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.main_menu_move_to)
            .setItems(labels) { _, which -> moveToIntent.onNext(requireNotNull(destinations[which].category)) }
            .setNegativeButton(R.string.button_cancel, null)
            .show()
    }

    override fun showRenameDialog(conversationName: String) =
        TextInputDialog(
            this,
            getString(R.string.info_name),
            renameConversationIntent::onNext
        )
            .setText(conversationName)
            .show()

    override fun showChangelog(changelog: ChangelogManager.CumulativeChangelog) =
        changelogDialog.show(changelog)

    override fun showArchivedSnackbar(countConversationsArchived: Int, isArchiving: Boolean) =
        Snackbar.make(
            binding.drawerLayout,
            if (isArchiving) {
                resources.getQuantityString(R.plurals.toast_archived, countConversationsArchived, countConversationsArchived)
            } else {
                resources.getQuantityString(R.plurals.toast_unarchived, countConversationsArchived, countConversationsArchived)
            },
            if (countConversationsArchived < 10) Snackbar.LENGTH_LONG
            else Snackbar.LENGTH_INDEFINITE
        ).let {
            it.setAction(R.string.button_undo) { undoArchiveIntent.onNext(Unit) }
            it.setActionTextColor(colors.theme().theme)
            it.show()
        }

    override fun onCreateOptionsMenu(menu: Menu?) =
        menu?.let {
            menuInflater.inflate(R.menu.main, it)
            super.onCreateOptionsMenu(it)
        } ?: false

    override fun onOptionsItemSelected(item: MenuItem) =
        optionsItemIntent.onNext(item.itemId).let { true }

    override fun onBackPressed() = backPressedSubject.onNext(NavItem.BACK)

    override fun drawerToggled(opened: Boolean) {
        if (opened) {
            dismissKeyboard()
            if (!binding.drawer.inbox.isInTouchMode)
                binding.drawer.inbox.requestFocus()
        } else
            binding.toolbarSearch.requestFocus()
    }
}
