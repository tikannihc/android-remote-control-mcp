package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import android.content.Intent
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("TermuxApprovalIntents")
class TermuxApprovalIntentsTest {
    private val coordinator = mockk<TermuxApprovalCoordinator>(relaxed = true)

    private fun intent(
        id: Int?,
        approved: Boolean?,
    ): Intent =
        mockk {
            every { hasExtra(TermuxApprovalIntents.EXTRA_REQUEST_ID) } returns (id != null)
            every { hasExtra(TermuxApprovalIntents.EXTRA_APPROVED) } returns (approved != null)
            every {
                getIntExtra(TermuxApprovalIntents.EXTRA_REQUEST_ID, any())
            } answers { id ?: secondArg() }
            every {
                getBooleanExtra(TermuxApprovalIntents.EXTRA_APPROVED, any())
            } answers { approved ?: secondArg() }
        }

    @Test
    fun `approve resolves as approved`() {
        TermuxApprovalIntents.resolve(intent(3, true), coordinator)

        verify(exactly = 1) { coordinator.resolve(3, true) }
    }

    @Test
    fun `deny resolves as denied`() {
        TermuxApprovalIntents.resolve(intent(3, false), coordinator)

        verify(exactly = 1) { coordinator.resolve(3, false) }
    }

    @Test
    fun `missing extras are ignored`() {
        TermuxApprovalIntents.resolve(intent(null, true), coordinator)
        TermuxApprovalIntents.resolve(intent(3, null), coordinator)
        TermuxApprovalIntents.resolve(intent(null, null), coordinator)

        verify(exactly = 0) { coordinator.resolve(any(), any()) }
    }

    @Test
    fun `non positive request id is ignored`() {
        TermuxApprovalIntents.resolve(intent(0, true), coordinator)
        TermuxApprovalIntents.resolve(intent(-1, true), coordinator)

        verify(exactly = 0) { coordinator.resolve(any(), any()) }
    }
}
