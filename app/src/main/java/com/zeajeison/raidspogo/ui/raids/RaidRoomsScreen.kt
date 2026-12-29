package com.zeajeison.raidspogo.ui.raids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun RaidRoomsScreen(
    catalogViewModel: RaidCatalogViewModel = viewModel(),
    queueViewModel: QueueViewModel = viewModel(),
    initialShowCatalog: Boolean = true,
    initialCategory: String? = null,
    initialBossId: String? = null
) {
    LaunchedEffect(initialShowCatalog, initialCategory) {
        if (initialCategory != null) {
            catalogViewModel.selectCategory(initialCategory)
        }
    }
    RaidCatalogScreen(
        catalogViewModel = catalogViewModel,
        queueViewModel = queueViewModel,
        initialBossId = initialBossId
    )
}
