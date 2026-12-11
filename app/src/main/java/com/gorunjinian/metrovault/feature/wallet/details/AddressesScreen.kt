package com.gorunjinian.metrovault.feature.wallet.details

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.components.MetroTopBar
import com.gorunjinian.metrovault.core.ui.util.AddressFormatter
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.service.psbt.AddressIndexBound
import kotlinx.coroutines.launch

/** Addresses loaded per "Show More" step. */
private const val BATCH_SIZE = 20

/**
 * The loaded part of one chain's address list: indices `0 until addresses.size`. The screen grows
 * it one [BATCH_SIZE] batch at a time.
 */
private data class AddressWindow(val addresses: List<BitcoinAddress> = emptyList()) {
    val loadedEnd: Int get() = addresses.size
    val isLoaded: Boolean get() = addresses.isNotEmpty()

    /**
     * Whether "Show More" has anything left to load. The list ends where the review screen starts
     * flagging the wallet's outputs as UNTRACKED, so it never offers an address the review would flag.
     */
    val canLoadMore: Boolean get() = isLoaded && loadedEnd < AddressIndexBound.ADDRESS_INDEX_LIMIT

    /** Tab-label suffix: the inclusive index range currently loaded, e.g. "0-39". */
    val rangeLabel: String get() = if (isLoaded) "0-${loadedEnd - 1}" else "…"
}


@Composable
fun AddressesScreen(
    wallet: Wallet,
    initialTabIndex: Int = 0,
    onBack: () -> Unit,
    onAddressSelected: (address: String, index: Int, isChange: Boolean) -> Unit,
) {
    var selectedTabIndex by remember { mutableIntStateOf(initialTabIndex) }

    // Sync selectedTabIndex when initialTabIndex changes (e.g., returning from back stack)
    LaunchedEffect(initialTabIndex) {
        selectedTabIndex = initialTabIndex
    }

    // Separate windows for receive and change addresses
    var receiveWindow by remember { mutableStateOf(AddressWindow()) }
    var changeWindow by remember { mutableStateOf(AddressWindow()) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // Show FAB when scrolled down
    val showScrollToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 5 }
    }

    fun AddressWindow.withMore(isChange: Boolean): AddressWindow {
        if (isLoaded && !canLoadMore) return this
        val result = wallet.generateAddresses(
            count = minOf(BATCH_SIZE.toLong(), AddressIndexBound.ADDRESS_INDEX_LIMIT - loadedEnd).toInt(),
            offset = loadedEnd,
            isChange = isChange
        ) ?: return this
        return copy(addresses = addresses + result)
    }

    // The first batch of each chain
    LaunchedEffect(Unit) {
        receiveWindow = receiveWindow.withMore(isChange = false)
        changeWindow = changeWindow.withMore(isChange = true)
    }

    Scaffold(
        topBar = {
            MetroTopBar(
                title = "Addresses",
                onBack = onBack
            )
        },
        floatingActionButton = {
            if (showScrollToTop) {
                FloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            listState.animateScrollToItem(0)
                        }
                    }
                ) {
                    Icon(painter = painterResource(R.drawable.ic_keyboard_arrow_up), contentDescription = "Scroll to top")
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            SecondaryTabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = Color.Transparent
            ) {
                Tab(
                    selected = selectedTabIndex == 0,
                    onClick = { selectedTabIndex = 0 },
                    text = { Text("Receive (${receiveWindow.rangeLabel})") }
                )
                Tab(
                    selected = selectedTabIndex == 1,
                    onClick = { selectedTabIndex = 1 },
                    text = { Text("Change (${changeWindow.rangeLabel})") }
                )
            }

            val isChangeTab = selectedTabIndex == 1
            val window = if (isChangeTab) changeWindow else receiveWindow
            val loadMore: () -> Unit = {
                if (isChangeTab) changeWindow = changeWindow.withMore(true)
                else receiveWindow = receiveWindow.withMore(false)
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(window.addresses, key = { it.index }) { addressInfo ->
                    ElevatedCard(
                        onClick = {
                            onAddressSelected(addressInfo.address, addressInfo.index, addressInfo.isChange)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            ) {
                                Text(
                                    text = "${addressInfo.index}",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = AddressFormatter.formatTruncatedAddress(addressInfo.address),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }

                // Not shown until the window is loaded: otherwise it is the sole item on
                // first composition, and when the addresses arrive above it the keyed
                // list would keep it in view and open the screen scrolled to the bottom.
                if (window.canLoadMore) {
                    item(key = "show_more") {
                        Button(
                            onClick = loadMore,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            Text("Show More")
                        }
                    }
                }
            }
        }
    }
}
