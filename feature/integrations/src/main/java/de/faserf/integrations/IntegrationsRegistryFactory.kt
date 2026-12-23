// SPDX-License-Identifier: MIT
package de.faserf.integrations

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.IntegrationRegistry
import de.faserf.integrations.aegisbot.AegisBotConnector
import de.faserf.integrations.dbf.DbfApiClient
import de.faserf.integrations.dbf.DbfConnector
import de.faserf.integrations.financehub.FinanceHubConnector
import de.faserf.integrations.openwrt.OpenWrtConnector
import de.faserf.integrations.paperless.PaperlessClient
import de.faserf.integrations.paperless.PaperlessConnector
import de.faserf.integrations.shielddns.ShieldDnsConnector
import de.faserf.integrations.tailscale.TailscaleApiClient
import de.faserf.integrations.tailscale.TailscaleConnector
import de.faserf.integrations.tailscale.TailscaleMonitor
import de.faserf.privatedns.PrivateDnsController

/** Builds the unified [IntegrationRegistry] wired to the user's encrypted [EcosystemConfigStore]. */
object IntegrationsRegistryFactory {
    fun build(context: Context, configStore: EcosystemConfigStore): IntegrationRegistry {
        val cfgProvider = { configStore.current }
        val haBridge = HaPanelAuthBridge(
            haBaseUrlProvider = { cfgProvider().haUrl.ifBlank { cfgProvider().haPublicUrl } },
            haTokenProvider = { cfgProvider().haToken },
        )
        val dnsCtrl = runCatching { PrivateDnsController.create(context) }.getOrNull()
        val dbfClient = DbfApiClient(baseUrlProvider = { cfgProvider().dbfBaseUrl })
        val paperlessClient = PaperlessClient({ cfgProvider().paperlessUrl }, { cfgProvider().paperlessToken })
        val tailscaleApi = TailscaleApiClient({ cfgProvider().tailscaleApiUrl }, { cfgProvider().tailscaleApiKey })
        val tailscaleMonitor = TailscaleMonitor(context)

        return IntegrationRegistry(
            listOf(
                TailscaleConnector(tailscaleMonitor, tailscaleApi),
                DbfConnector(dbfClient) {
                    cfgProvider().dbfFavoriteStations.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                },
                FinanceHubConnector(haBridge),
                OpenWrtConnector(haBridge, defaultWolMacProvider = { cfgProvider().wolMac }),
                ShieldDnsConnector(
                    directUrlProvider = { cfgProvider().shieldDnsUrl },
                    tokenProvider = { cfgProvider().shieldDnsToken },
                    dotHostnameProvider = { cfgProvider().shieldDnsDotHost },
                    haBridge = haBridge,
                    privateDnsController = dnsCtrl,
                ),
                AegisBotConnector(
                    directUrlProvider = { cfgProvider().aegisBotUrl },
                    tokenProvider = { cfgProvider().aegisBotToken },
                    haBridge = haBridge,
                ),
                PaperlessConnector({ cfgProvider().paperlessUrl }, paperlessClient),
            ),
        )
    }
}
