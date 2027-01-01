package com.zeajeison.raidspogo.ui.raids

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zeajeison.raidspogo.data.raids.RaidBoss
import com.zeajeison.raidspogo.data.raids.RaidCatalogRepository
import com.zeajeison.raidspogo.data.raids.raidCategoryOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RaidCatalogUiState(
    val bosses: List<RaidBoss> = emptyList(),
    val categories: List<String> = emptyList(),
    val selectedCategory: String = "Todas",
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isOfflineData: Boolean = false,
    val updatedAt: String? = null,
    val refreshMessage: String? = null,
    val errorMessage: String? = null
) {
    val visibleBosses: List<RaidBoss>
        get() = if (selectedCategory == "Todas") bosses
        else bosses.filter { it.category == selectedCategory }
}

class RaidCatalogViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = RaidCatalogRepository(application)
    private val _uiState = MutableStateFlow(RaidCatalogUiState())
    val uiState: StateFlow<RaidCatalogUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) {
                repository.loadCached()
            }
            cached?.let { publish(it, offline = true) }
            refreshCatalog(force = false)
        }
    }

    fun selectCategory(category: String) {
        _uiState.value = _uiState.value.copy(selectedCategory = category)
    }

    fun refreshCatalog(force: Boolean = true) {
        if (_uiState.value.isRefreshing) return
        _uiState.value = _uiState.value.copy(
            isLoading = _uiState.value.bosses.isEmpty(),
            isRefreshing = true,
            refreshMessage = null,
            errorMessage = null
        )
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) {
                    repository.downloadCatalog(force = force)
                }
                publish(catalog, offline = false)
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isOfflineData = _uiState.value.bosses.isNotEmpty(),
                    refreshMessage = null,
                    errorMessage = if (_uiState.value.bosses.isEmpty()) {
                        "No fue posible descargar el catálogo. Comprueba tu conexión e inténtalo de nuevo."
                    } else {
                        "No se pudo actualizar. Se conservan los últimos datos descargados."
                    }
                )
            }
        }
    }

    private fun publish(
        catalog: com.zeajeison.raidspogo.data.raids.RaidCatalog,
        offline: Boolean,
        refreshMessage: String? = null
    ) {
        val previousCategory = _uiState.value.selectedCategory
        val requiredCategories = listOf(
            "Todas",
            "Nivel 5",
            "Mega",
            "Nivel 3",
            "Nivel 1",
            "Oscuro Nivel 5",
            "Oscuro Nivel 3",
            "Oscuro Nivel 1",
            "Dinamax Nivel 6",
            "Dinamax Nivel 5",
            "Dinamax Nivel 3",
            "Dinamax Nivel 2",
            "Dinamax Nivel 1",
            "Gigamax"
        )
        val additionalCategories = catalog.bosses
            .map { it.category }
            .distinct()
            .filterNot { it in requiredCategories }
            .sortedWith(compareBy<String> { raidCategoryOrder(it) }.thenBy { it })
        val categories = requiredCategories + additionalCategories
        _uiState.value = RaidCatalogUiState(
            bosses = catalog.bosses,
            categories = categories,
            selectedCategory = previousCategory.takeIf { it in categories } ?: "Todas",
            isLoading = false,
            isRefreshing = false,
            isOfflineData = offline,
            updatedAt = catalog.updatedAt,
            refreshMessage = refreshMessage
        )
    }
}
