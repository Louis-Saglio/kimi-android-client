package fr.louissaglio.kimi.android.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import fr.louissaglio.kimi.android.data.chat.EditDiffs
import fr.louissaglio.kimi.android.data.chat.ToolPayload
import fr.louissaglio.kimi.android.navigation.EditDiff
import javax.inject.Inject

/** No StateFlow: nothing on this screen changes after construction. [payload] is null
 * after process death, when the store lost the staged entry. */
@HiltViewModel
class EditDiffViewModel @Inject constructor(
    toolContentStore: ToolContentStore,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val routeArgs: EditDiff = savedStateHandle.toRoute()

    val toolCallId: String = routeArgs.toolCallId

    val payload: ToolPayload.Edit? = toolContentStore.consume(routeArgs.toolCallId)?.payload as? ToolPayload.Edit

    val diff: EditDiffs.Model? = payload?.let { EditDiffs.of(it.oldString, it.newString) }
}
