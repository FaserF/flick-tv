// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integrations.financehub.FinanceHubConnector
import de.faserf.integrations.paperless.PaperlessClient
import de.faserf.pixelai.GoogleAiSearchLauncher
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SearchSecondaryAction
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider

/** Live Finance Hub provider (HA `finance_hub` sensors, accounts, invoices/Rechnungen, sub-tabs). */
class PhoneFinanceSearchProvider(
    private val cfgProvider: () -> FaserfRuntimeConfig,
    private val enabledProvider: () -> Boolean,
    private val ecosystem: FaserfEcosystemHost?,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "finance_hub"
    override val scope: SearchScope = SearchScope.FINANCE
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        if (!enabledProvider()) return emptyList()
        val q = query.cleanQuery.trim()
        if (!query.isExplicitCommand && q.length < 3) return emptyList()
        val cfg = cfgProvider()
        val bridge = HaPanelAuthBridge({ cfg.haUrl }, { cfg.haToken })
        val connector = FinanceHubConnector(bridge)
        val hits = connector.searchFinance(q, maxResults = 6)
        return hits.mapIndexed { idx, hit ->
            UniversalSearchItem(
                id = hit.id,
                kind = if (hit.isInvoiceOrBill) SearchResultKind.FINANCE_INVOICE else SearchResultKind.FINANCE_METRIC,
                scope = SearchScope.FINANCE,
                title = hit.title,
                subtitle = hit.subtitle,
                badge = hit.valueText.takeIf { it.isNotBlank() },
                iconKey = if (hit.isInvoiceOrBill) "invoice" else "finance",
                baseScore = (if (query.isExplicitCommand) 96.0 else 76.0) - idx * 2.0,
                onPrimaryAction = {
                    onCloseDrawer()
                    ecosystem?.openOverlay(EcosystemOverlay.HaHybridApp("finance_hub"))
                },
            )
        }
    }
}

/** Live Paperless-ngx full-text document search with direct web details & PDF preview actions. */
class PhonePaperlessSearchProvider(
    private val context: Context,
    private val cfgProvider: () -> FaserfRuntimeConfig,
    private val enabledProvider: () -> Boolean,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "paperless_ngx"
    override val scope: SearchScope = SearchScope.PAPERLESS
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        if (!enabledProvider()) return emptyList()
        val q = query.cleanQuery.trim()
        if (!query.isExplicitCommand && q.length < 3) return emptyList()
        val cfg = cfgProvider()
        val client = PaperlessClient({ cfg.paperlessUrl }, { cfg.paperlessToken })
        if (!client.isConfigured()) return emptyList()

        val docs = client.searchDocuments(q, pageSize = if (query.isExplicitCommand) 10 else 5)
            .getOrDefault(emptyList())

        return docs.mapIndexed { idx, doc ->
            val sub = buildList {
                if (doc.created.isNotBlank()) add(doc.created)
                if (doc.correspondent.isNotBlank()) add(doc.correspondent)
                if (doc.documentType.isNotBlank()) add(doc.documentType)
                if (isEmpty() && doc.snippet.isNotBlank()) add(doc.snippet.take(64))
            }.joinToString(" · ")
            UniversalSearchItem(
                id = "doc:${doc.id}",
                kind = SearchResultKind.PAPERLESS_DOC,
                scope = SearchScope.PAPERLESS,
                title = doc.title,
                subtitle = sub.ifBlank { "Paperless-ngx" },
                badge = "PDF",
                iconKey = "document",
                baseScore = (if (query.isExplicitCommand) 98.0 else 74.0) - idx * 2.0,
                inlineControl = InlineControl.QuickActions(
                    listOf(
                        SearchSecondaryAction("pdf", "PDF", "pdf") {
                            onCloseDrawer()
                            GoogleAiSearchLauncher.openUrlInBrowser(context, doc.pdfUrl)
                        },
                    ),
                ),
                onPrimaryAction = {
                    onCloseDrawer()
                    GoogleAiSearchLauncher.openUrlInBrowser(context, doc.webUrl)
                },
            )
        }
    }
}
