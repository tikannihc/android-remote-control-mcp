package com.danielealbano.androidremotecontrolmcp.di

import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalCoordinator
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalCoordinatorImpl
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalNotifier
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalNotifierImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class TermuxModule {
    @Binds
    @Singleton
    abstract fun bindTermuxApprovalCoordinator(
        impl: TermuxApprovalCoordinatorImpl,
    ): TermuxApprovalCoordinator

    @Binds
    @Singleton
    abstract fun bindTermuxApprovalNotifier(
        impl: TermuxApprovalNotifierImpl,
    ): TermuxApprovalNotifier
}
