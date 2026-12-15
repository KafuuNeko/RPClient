package me.kafuuneko.rpclient.ui.widgets

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure

/** 设置、索引和检查器共用的脱敏错误文案。 */
@StringRes
internal fun VectorFailure.vectorFailureLabel(): Int = when (this) {
    VectorFailure.InvalidSettings -> R.string.vector_invalid
    VectorFailure.Credentials, VectorFailure.Unauthorized -> R.string.generation_error_unauthorized
    VectorFailure.Forbidden -> R.string.generation_error_forbidden
    VectorFailure.RateLimited -> R.string.generation_error_rate_limited
    VectorFailure.Input, VectorFailure.TooLong -> R.string.vector_input
    VectorFailure.Network -> R.string.generation_error_network
    VectorFailure.InvalidResponse -> R.string.vector_response
    VectorFailure.Timeout -> R.string.vector_timeout
    VectorFailure.Dimension -> R.string.vector_retest
    VectorFailure.Changed -> R.string.vector_authorize
    VectorFailure.Storage -> R.string.vector_storage
    VectorFailure.Cancelled -> R.string.agent_state_cancelled
}
