package com.cardtrack.ui.transactions

import com.cardtrack.data.PayMethod
import com.cardtrack.domain.Category
import com.cardtrack.domain.Period

/**
 * Opens Activity with these filters, so a tap on the dashboard shows exactly the transactions
 * behind the number that was tapped. [period] null = all time.
 */
data class ActivityRequest(
    val period: Period?,
    val cardId: Long? = null,
    val method: PayMethod? = null,
    val category: Category? = null,
)
