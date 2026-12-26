package io.github.touhougo.chogumi.feature.explore.di

import io.github.touhougo.chogumi.core.model.SearchCriteria
import io.github.touhougo.chogumi.core.model.ShelfVisit
import io.github.touhougo.chogumi.feature.explore.ExploreViewModel
import io.github.touhougo.chogumi.feature.explore.SearchViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val exploreModule = module {
    viewModel { ExploreViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { params ->
        SearchViewModel(
            get(), get(), get(), get(), get(), get(),
            criteria = params.getOrNull<SearchCriteria>(),
            title = params.getOrNull<String>(),
            openFilters = params.getOrNull<Boolean>() ?: false,
            shelf = params.getOrNull<ShelfVisit>(),
        )
    }
}
