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

import android.content.Context
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDisposable
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.classifier.Category
import dev.octoshrimpy.quik.common.Navigator
import dev.octoshrimpy.quik.common.base.QkPresenter
import dev.octoshrimpy.quik.interactor.DeleteOldOtps
import dev.octoshrimpy.quik.service.OtpRetentionService
import dev.octoshrimpy.quik.util.Preferences
import dev.octoshrimpy.quik.worker.ClassifyExistingMessagesWorker
import io.reactivex.rxkotlin.plusAssign
import javax.inject.Inject

class MessageSortingPresenter @Inject constructor(
    private val context: Context,
    private val navigator: Navigator,
    private val prefs: Preferences,
    private val deleteOldOtps: DeleteOldOtps
) : QkPresenter<MessageSortingView, MessageSortingState>(
    MessageSortingState(prefs.autoSortEnabled.get())
) {

    init {
        disposables += prefs.autoSortEnabled.asObservable()
            .subscribe { enabled -> newState { copy(autoSortEnabled = enabled) } }

        val otpRetentionLabels = context.resources.getStringArray(R.array.otp_retention_labels)
        val otpRetentionIds = context.resources.getIntArray(R.array.otp_retention_ids)
        disposables += prefs.otpRetentionDays.asObservable()
            .subscribe { days ->
                val index = otpRetentionIds.indexOf(days)
                newState { copy(otpRetentionSummary = otpRetentionLabels[index], otpRetentionId = days) }
            }
    }

    override fun bindIntents(view: MessageSortingView) {
        super.bindIntents(view)

        view.preferenceClicks()
            .autoDisposable(view.scope())
            .subscribe { preference ->
                when (preference.id) {
                    R.id.autoSort -> {
                        val enabled = !prefs.autoSortEnabled.get()
                        prefs.autoSortEnabled.set(enabled)
                        // Messages that arrived while auto-sort was off have no category; sort them
                        // now (the backfill only touches uncategorized messages).
                        if (enabled) ClassifyExistingMessagesWorker.trigger(context)
                    }
                    R.id.notificationsPersonal -> navigator.showCategoryNotificationSettings(Category.PERSONAL.name)
                    R.id.notificationsPromotional -> navigator.showCategoryNotificationSettings(Category.PROMOTIONAL.name)
                    R.id.notificationsTransactional -> navigator.showCategoryNotificationSettings(Category.TRANSACTIONAL.name)
                    R.id.otpRetention -> view.showOtpRetentionPicker()
                    R.id.senderRules -> view.showSenderRules()
                    R.id.sortExisting -> view.showSortExistingConfirmDialog()
                    R.id.trustedSenders -> view.showTrustedSenders()
                }
            }

        view.customTabClicks()
            .autoDisposable(view.scope())
            .subscribe { tabId -> navigator.showCategoryNotificationSettings(tabId) }

        view.confirmSortExistingIntent()
            .autoDisposable(view.scope())
            .subscribe { ClassifyExistingMessagesWorker.trigger(context) }

        view.otpRetentionSelected()
            .autoDisposable(view.scope())
            .subscribe { days ->
                prefs.otpRetentionDays.set(days)
                when (days) {
                    0 -> OtpRetentionService.cancelJob(context)
                    else -> {
                        OtpRetentionService.scheduleJob(context)
                        deleteOldOtps.execute(Unit)
                    }
                }
            }
    }

}
