# Sourced by the three non-release unit jobs. Release always runs the complete
# common suite. Repeat variant contracts (including debug-only assumptions)
# and every development-only class on the applicable PR variants. The policy
# tests check these lists against source and reject unreviewed new source sets.
variant_tests=()
case "$1" in
  Debug|Qa|Optimized) ;;
  *) echo "Unknown unit variant: $1" >&2; exit 64 ;;
esac
if [[ "${GITHUB_EVENT_NAME:?}" == pull_request ]]; then
  # Only the reviewed debug probe IDs/strings are variant-specific. Compare
  # the complete committed tree, including localized values, on this exact
  # checkout. New overlays may change even indirect consumers of resources.
  if [[ -d app/src/debug/res ]]; then
    probe_tree=$(git rev-parse --verify HEAD:app/src/debug/res)
    if [[ "$probe_tree" != 6f0879741c9015837f05780d3b7f00a21c7a57d8 ]]; then
      echo "Changed debug resources: running the complete unit suite." >&2
      return 0
    fi
  fi
  for overlay in app/src/{debug,qa,optimized,release}/assets app/src/{qa,optimized,release}/res; do
    if [[ -e "$overlay" || -L "$overlay" ]]; then
      echo "Variant resource overlay: running the complete unit suite." >&2
      return 0
    fi
  done
  variant_tests=(
    --tests AfirmaAdmissionAndRouterPropertyTest
    --tests AfirmaJavascriptShimAssemblerTest
    --tests AfirmaJavascriptShimFragmentTest
    --tests AfirmaJavascriptShimTest
    --tests AppContainerConstructionTest
    --tests AppRootTest
    --tests ApplicationIdentityContractTest
    --tests Astra11CertificateHelpSaveableTest
    --tests Astra11RetentionSelectorA11yTest
    --tests Astra12CookieCompatibilityDialogTest
    --tests BatchBridgeSigningRoutesTest
    --tests BatchSigningCoordinatorTest
    --tests BrowserAddressResourcesTest
    --tests BrowserBatchSecurityRegressionTest
    --tests BrowserProfileSecurityRegressionTest
    --tests BrowserSecurityRegressionTest
    --tests BrowserTrustControllerTest
    --tests BuildVariantSecureTunnelRuntimeFactoryTest
    --tests CaibAfirmaJavascriptShimTest
    --tests CanariasAfirmaJavascriptShimTest
    --tests CatalogAddressScreenTest
    --tests CatalogBrowserHardeningTest
    --tests CatalogGoldenIntentTest
    --tests CatalogLocationSecurityTest
    --tests CatalogMultilingualSearchPropertyTest
    --tests CatalogRepositoryIndexTest
    --tests CatalogSmokeControllerTest
    --tests CertificateEntryChooserTest
    --tests CertificateExpirationNoticeTest
    --tests CertificatePasswordErgonomicsTest
    --tests CertificateRepoAndPinnedContractsPropertyTest
    --tests CertificateRepoAndReminderBoundaryTest
    --tests ClientAuthNavigationAuthorizerTest
    --tests ClientAuthRequestHandlerTest
    --tests ClientAuthWebViewClientTest
    --tests CookieNetworkWebViewTest
    --tests CookiePortalFlowTest
    --tests EuskadiAfirmaJavascriptShimTest
    --tests ExternalAfirmaEntryActivityTest
    --tests ExternalAppLinkTest
    --tests ExternalAppNavigationTest
    --tests ExternalEntryAndAddressPolicyPropertyTest
    --tests FirmaPhoneJourneyTest
    --tests FirmaShellPolicyTest
    --tests FirmaShellTest
    --tests FirstRunCopyTest
    --tests HomeCredentialSheetTest
    --tests HttpAuthAndTrustHardeningPropertyTest
    --tests HttpAuthDelegationTest
    --tests InteractiveClientAuthWiringTest
    --tests JuntaWebViewClientTest
    --tests LaRiojaTlsContractTest
    --tests LegalInformationDialogTest
    --tests LocalizedResourcesTest
    --tests MainActivityCatalogStartupTest
    --tests MainActivityConfigurationContractTest
    --tests MainActivityDocumentEntryTest
    --tests MainActivityExternalAfirmaTest
    --tests MainActivityHardeningTest
    --tests MainActivityNativeAfirmaSaveLifecycleTest
    --tests MainActivityRootNavigationTest
    --tests ManifestIpcHardeningTest
    --tests MelillaBatchSigningAdapterTest
    --tests MiniAppletBridgeAdapterTest
    --tests NativeCadesPolicyConsentTest
    --tests NetworkPoliciesAndSocketFactoryPropertyTest
    --tests OfflineVerificationEntryTest
    --tests PdfAFontUseTest
    --tests PopupProfileAdaptersPropertyTest
    --tests PortalCatalogRepositoryTest
    --tests PortalCatalogScreenTest
    --tests PortalCatalogViewModelTest
    --tests PortalUnprofiledLaunchTest
    --tests ProfileRoutingInvariantPropertyTest
    --tests PublicPortalCatalogParserTest
    --tests RemainingStringsI18nRegressionTest
    --tests RuntimeProfilePolicyTest
    --tests RuntimeProfileScopeTest
    --tests SavedCertificatesKeystoreSectionTest
    --tests SavedCertificatesSectionTest
    --tests SecureTunnelBuildConfigurationTest
    --tests SessionThirdPartyCookiesLifecycleTest
    --tests SharedOriginCharacterizationTest
    --tests ShimFeatureCatalogResolverScriptTest
    --tests ShimFeatureCatalogResolverTest
    --tests SigningModuleRegistryRegressionTest
    --tests SigningOrchestratorStateMachinePropertyTest
    --tests SigningOrchestratorTest
    --tests SiteProfileCatalogParserTest
    --tests SiteProfileCatalogResourceTest
    --tests SmartUploadAssistantSheetTest
    --tests SmartUploadCameraTest
    --tests SmartUploadChooserTest
    --tests SmartUploadReviewSheetTest
    --tests SpainRegionResolverAndPrefsPropertyTest
    --tests StaticBridgeJavascriptCacheTest
    --tests TrustedJuntaWebViewTest
    --tests UniversalAfirmaNavigationPolicyTest
    --tests UniversalAutoFirmaCatalogDispatchTest
    --tests UniversalCatalogLaunchTest
    --tests V15HealthUiTest
    --tests VerificationJournalSafTest
    --tests VisualResourceContractTest
    --tests Wave12HomeOnboardingTest
    --tests Wave13CertErrorAndDialogsTest
    --tests Wave14CatalogTaskAliasesTest
    --tests Wave17PracticalHelpDialogTest
    --tests Wave22CookieCompatibilityPresentationTest
    --tests Wave26HomeOneScreenAndLocaleTest
    --tests Wave37HomeOnboardingCompactFitTest
    --tests WebMessageBridgeBurgosBatchTest
    --tests WebMessageBridgeCaibBatchTest
    --tests WebMessageBridgeEuskadiClientAuthTest
    --tests WebMessageBridgeExtremaduraBatchTest
    --tests WebMessageBridgeHuescaBatchTest
    --tests WebMessageBridgeLaPalmaBatchTest
    --tests WebMessageBridgeLugoBatchTest
    --tests WebMessageBridgeMelillaCancellationTest
  )
  if [[ "$1" == Debug || "$1" == Qa ]]; then
    variant_tests+=(
      --tests ProtocolObservationRecorderTest
      --tests QaOneShotTunnelCredentialProviderTest
    )
  fi
fi
