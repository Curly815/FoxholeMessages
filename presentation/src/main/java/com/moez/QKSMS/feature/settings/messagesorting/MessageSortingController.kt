/*
 * Copyright (C) 2026 Foxhole Messages contributors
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
package dev.octoshrimpy.quik.feature.settings.messagesorting

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import com.bluelinelabs.conductor.RouterTransaction
import com.jakewharton.rxbinding2.view.clicks
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.QkChangeHandler
import dev.octoshrimpy.quik.common.QkDialog
import dev.octoshrimpy.quik.common.base.QkController
import dev.octoshrimpy.quik.common.widget.PreferenceView
import dev.octoshrimpy.quik.databinding.MessageSortingControllerBinding
import dev.octoshrimpy.quik.feature.settings.messagesorting.senders.SenderRulesController
import dev.octoshrimpy.quik.feature.settings.messagesorting.senders.TrustedSendersController
import dev.octoshrimpy.quik.injection.appComponent
import dev.octoshrimpy.quik.util.CustomTabs
import dev.octoshrimpy.quik.util.Preferences
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDisposable
import io.reactivex.Observable
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import javax.inject.Inject

class MessageSortingController :
    QkController<MessageSortingControllerBinding, MessageSortingView, MessageSortingState, MessageSortingPresenter>(),
    MessageSortingView {

    @Inject override lateinit var presenter: MessageSortingPresenter
    @Inject lateinit var otpRetentionDialog: QkDialog
    @Inject lateinit var prefs: Preferences

    private val confirmSortExistingSubject: Subject<Unit> = PublishSubject.create()
    private val customTabClicksSubject: Subject<String> = PublishSubject.create()

    init {
        appComponent.inject(this)
        retainViewMode = RetainViewMode.RETAIN_DETACH
    }

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup): MessageSortingControllerBinding =
        MessageSortingControllerBinding.inflate(inflater, container, false)

    override fun onViewCreated() {
        otpRetentionDialog.adapter.setData(R.array.otp_retention_labels, R.array.otp_retention_ids)
    }

    override fun onAttach(view: View) {
        super.onAttach(view)
        presenter.bindIntents(this)
        setTitle(R.string.message_sorting_title)
        showBackButton(true)
        showCustomTabRows()
    }

    /**
     * One notification-settings row per custom inbox tab. Rebuilt on every attach, so tabs that
     * were added, renamed or deleted since the screen was last shown are reflected.
     */
    private fun showCustomTabRows() {
        val container = binding.customTabNotifications
        container.removeAllViews()
        CustomTabs.parse(prefs.customTabs.get()).forEach { tab ->
            val row = LayoutInflater.from(container.context)
                .inflate(R.layout.message_sorting_custom_tab_row, container, false) as PreferenceView
            row.title = tab.name
            row.clicks().autoDisposable(scope()).subscribe { customTabClicksSubject.onNext(tab.id) }
            container.addView(row)
        }
    }

    override fun render(state: MessageSortingState) {
        binding.autoSort.checkbox?.isChecked = state.autoSortEnabled
        binding.otpRetention.summary = state.otpRetentionSummary
        otpRetentionDialog.adapter.selectedItem = state.otpRetentionId
    }

    override fun preferenceClicks(): Observable<PreferenceView> =
        (0 until binding.preferences.childCount)
            .map { index -> binding.preferences.getChildAt(index) }
            .mapNotNull { child -> child as? PreferenceView }
            .map { preference -> preference.clicks().map { preference } }
            .let { Observable.merge(it) }

    override fun confirmSortExistingIntent(): Observable<*> = confirmSortExistingSubject

    override fun customTabClicks(): Observable<String> = customTabClicksSubject

    override fun otpRetentionSelected(): Observable<Int> = otpRetentionDialog.adapter.menuItemClicks

    override fun showOtpRetentionPicker() = otpRetentionDialog.show(activity!!)

    override fun showSenderRules() {
        router.pushController(RouterTransaction.with(SenderRulesController())
            .pushChangeHandler(QkChangeHandler())
            .popChangeHandler(QkChangeHandler()))
    }

    override fun showTrustedSenders() {
        router.pushController(RouterTransaction.with(TrustedSendersController())
            .pushChangeHandler(QkChangeHandler())
            .popChangeHandler(QkChangeHandler()))
    }

    override fun showSortExistingConfirmDialog() {
        AlertDialog.Builder(activity!!)
            .setTitle(R.string.message_sorting_sort_existing_title)
            .setMessage(R.string.message_sorting_sort_existing_confirm_message)
            .setPositiveButton(R.string.button_continue) { _, _ -> confirmSortExistingSubject.onNext(Unit) }
            .setNegativeButton(R.string.button_cancel) { _, _ -> }
            .show()
    }

}
