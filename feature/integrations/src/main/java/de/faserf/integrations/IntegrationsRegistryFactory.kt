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
import de.faserf.integrations.mailhub.MailHubConnector
import de.faserf.integrations.openwrt.OpenWrtConnector
import de.faserf.integrations.paperless.PaperlessClient
import de.faserf.integrations.paperless.PaperlessConnector
import de.faserf.integrations.shielddns.ShieldDnsConnector
import de.faserf.integrations.tailscale.TailscaleApiClient
import de.faserf.integrations.tailscale.TailscaleConnector
import de.faserf.integrations.tailscale.TailscaleMonitor
import de.faserf.integrations.virtualandroid.VirtualAndroidApiClient
import de.faserf.integrations.virtualandroid.VirtualAndroidConnector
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
        val virtualAndroidApi = VirtualAndroidApiClient(
            baseUrlProvider = { cfgProvider().virtualAndroidUrl },
            tokenProvider = { cfgProvider().virtualAndroidApiToken },
        )

        return IntegrationRegistry(
            buildList {
                add(TailscaleConnector(tailscaleMonitor, tailscaleApi))
                add(DbfConnector(dbfClient) {
                    cfgProvider().dbfFavoriteStations.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                })
                add(FinanceHubConnector(haBridge))
                add(MailHubConnector(haBridge))
                add(OpenWrtConnector(haBridge, defaultWolMacProvider = { cfgProvider().wolMac }))
                add(ShieldDnsConnector(
                    directUrlProvider = { cfgProvider().shieldDnsUrl },
                    tokenProvider = { cfgProvider().shieldDnsToken },
                    dotHostnameProvider = { cfgProvider().shieldDnsDotHost },
                    haBridge = haBridge,
                    privateDnsController = dnsCtrl,
                ))
                add(AegisBotConnector(
                    directUrlProvider = { cfgProvider().aegisBotUrl },
                    tokenProvider = { cfgProvider().aegisBotToken },
                    haBridge = haBridge,
                ))
                add(PaperlessConnector({ cfgProvider().paperlessUrl }, paperlessClient))
                if (cfgProvider().virtualAndroidEnabled || cfgProvider().virtualAndroidUrl.isNotBlank()) {
                    add(
                        VirtualAndroidConnector(
                            enabledProvider = { cfgProvider().virtualAndroidEnabled },
                            apiClient = virtualAndroidApi,
                            haBridge = haBridge,
                            mailHubBadgeEnabledProvider = { cfgProvider().virtualAndroidMailHubBadgeEnabled },
                        ),
                    )
                }
            },
        )
    }
}
