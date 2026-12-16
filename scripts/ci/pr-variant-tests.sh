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
  if [[ ! -d app/src/debug/res || -L app/src/debug/res ]] ||
     ! probe_tree=$(git rev-parse --verify --quiet HEAD:app/src/debug/res) ||
     [[ "$probe_tree" != 6f0879741c9015837f05780d3b7f00a21c7a57d8 ]]; then
    echo "Missing or changed debug resources: running the complete unit suite." >&2
    return 0
  fi
  for overlay in app/src/{debug,qa,optimized,release}/assets app/src/{qa,optimized,release}/res; do
    if [[ -e "$overlay" || -L "$overlay" ]]; then
      echo "Variant resource overlay: running the complete unit suite." >&2
      return 0
    fi
  done
  variant_tests=(
    --tests AccedaProfileCatalogBindingTest
    --tests AemetMiniAppletBridgeTest
    --tests AfirmaAdmissionAndRouterPropertyTest
    --tests AfirmaJavascriptShimAssemblerTest
    --tests AfirmaJavascriptShimFragmentTest
    --tests AfirmaJavascriptShimTest
    --tests AfirmaUriInvariantsPropertyTest
    --tests AfirmaUriParserTest
    --tests AppContainerConstructionTest
    --tests AppNavigationHostTest
    --tests AppNavigationStateTest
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
    --tests CanariasMiniAppletBridgeTest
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
    --tests ClientCertPreferenceCoordinatorTest
    --tests CookieNetworkWebViewTest
    --tests CookiePortalFlowTest
    --tests DesktopSitePreferencesTest
    --tests DgtVerificationMiniAppletBridgeTest
    --tests EducationClientAuthProfileTest
    --tests ElHierroProfileCatalogBindingTest
    --tests EuskadiAfirmaJavascriptShimTest
    --tests EuskadiClientAuthPostBridgeAdapterTest
    --tests EuskadiClientAuthProfileTest
    --tests ExternalAfirmaEntryActivityTest
    --tests ExternalAppLinkTest
    --tests ExternalAppNavigationTest
    --tests ExternalEntryAndAddressPolicyPropertyTest
    --tests FirmaPhoneJourneyTest
    --tests FirmaRootPolicyTest
    --tests FirmaShellPolicyTest
    --tests FirmaShellTest
    --tests FirstRunCopyTest
    --tests FormenteraPortalProfileCatalogBindingTest
    --tests FormenteraProfileCatalogBindingTest
    --tests FuerteventuraMiniAppletBridgeTest
    --tests FuerteventuraOriginSourceTest
    --tests GranCanariaMiniAppletBridgeTest
    --tests GranCanariaOriginSourceTest
    --tests GvaClientAuthProfileTest
    --tests HomeCredentialSheetTest
    --tests HttpAuthAndTrustHardeningPropertyTest
    --tests HttpAuthDelegationTest
    --tests IacProfileCatalogBindingTest
    --tests IcacProfileCatalogBindingTest
    --tests IcoProfileCatalogBindingTest
    --tests IfefUniversalAfirmaE2ETest
    --tests ImportassClientAuthProfileTest
    --tests ImsersoProfileCatalogBindingTest
    --tests IneProfileCatalogBindingTest
    --tests InteractiveClientAuthWiringTest
    --tests IsciiiCertificateSelectionBridgeAdapterTest
    --tests IsciiiCertificateSelectionOriginSourceTest
    --tests IsfasProfileCatalogBindingTest
    --tests ItjProfileCatalogBindingTest
    --tests JccmProbeOriginSourceTest
    --tests JccmRegistroOriginSourceTest
    --tests JuntaNavigationDispatcherTest
    --tests JuntaNavigationPolicyTest
    --tests JuntaOriginPolicyTest
    --tests JuntaWebViewClientTest
    --tests LaGomeraProfileCatalogBindingTest
    --tests LaRiojaTlsContractTest
    --tests LanzaroteProfileCatalogBindingTest
    --tests LegalInformationDialogTest
    --tests LocalizedResourcesTest
    --tests MadridGestiona2PublicNavigationProfileTest
    --tests MadridSedeNavigationProfileTest
    --tests MainActivityCatalogStartupTest
    --tests MainActivityConfigurationContractTest
    --tests MainActivityDocumentEntryTest
    --tests MainActivityExternalAfirmaTest
    --tests MainActivityHardeningTest
    --tests MainActivityNativeAfirmaSaveLifecycleTest
    --tests MainActivityRootNavigationTest
    --tests ManifestIpcHardeningTest
    --tests MelillaBatchBridgeAdapterTest
    --tests MelillaBatchSigningAdapterTest
    --tests MinecoMiniAppletBridgeTest
    --tests MiniAppletBridgeAdapterTest
    --tests NativeAfirmaNavigationTest
    --tests NativeAfirmaSaveFlowTest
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
    --tests PublicBrowserSessionTest
    --tests PublicPortalCatalogParserTest
    --tests RedEsProfileCatalogBindingTest
    --tests RemainingStringsI18nRegressionTest
    --tests RuntimeProfilePolicyTest
    --tests RuntimeProfileScopeTest
    --tests SavedCertificatesKeystoreSectionTest
    --tests SavedCertificatesSectionTest
    --tests SecureTunnelBuildConfigurationTest
    --tests SeguridadSocialAutoFirmaNavigationPolicyTest
    --tests SessionThirdPartyCookiesLifecycleTest
    --tests SharedOriginCharacterizationTest
    --tests ShimFeatureCatalogResolverScriptTest
    --tests ShimFeatureCatalogResolverTest
    --tests SigningCoordinatorAndCodecsPropertyTest
    --tests SigningCoordinatorSecurityInvariantsTest
    --tests SigningCoordinatorTest
    --tests SigningModuleRegistryRegressionTest
    --tests SigningOrchestratorStateMachinePropertyTest
    --tests SigningOrchestratorTest
    --tests SiteProfileCatalogParserTest
    --tests SiteProfileCatalogResourceTest
    --tests SmartUploadAssistantSheetTest
    --tests SmartUploadCameraTest
    --tests SmartUploadChooserTest
    --tests SmartUploadReviewSheetTest
    --tests SoriaClientAuthProfileTest
    --tests SpainRegionResolverAndPrefsPropertyTest
    --tests StaticBridgeJavascriptCacheTest
    --tests ThirdPublicUniversalAfirmaE2ETest
    --tests TransparenciaMiniAppletBridgeTest
    --tests TransportesMiniAppletBridgeTest
    --tests TrustedJuntaWebViewTest
    --tests UgrOriginSourceTest
    --tests UnifiedNativeAfirmaRouteTest
    --tests UniversalAfirmaNavigationPolicyTest
    --tests UniversalAutoFirmaCatalogDispatchTest
    --tests UniversalCatalogLaunchTest
    --tests V15HealthUiTest
    --tests ValenciaCertificateSelectionBridgeAdapterTest
    --tests ValenciaCertificateSelectionOriginSourceTest
    --tests VerificationJournalSafTest
    --tests VisualResourceContractTest
    --tests Wave12HomeOnboardingTest
    --tests Wave13CertErrorAndDialogsTest
    --tests Wave14CatalogTaskAliasesTest
    --tests Wave17PracticalHelpDialogTest
    --tests Wave22CookieCompatibilityPresentationTest
    --tests Wave26HomeOneScreenAndLocaleTest
    --tests Wave27DesktopModeStartupTest
    --tests Wave37HomeOnboardingCompactFitTest
    --tests WebMessageBridgeBurgosBatchTest
    --tests WebMessageBridgeCaibBatchTest
    --tests WebMessageBridgeEuskadiClientAuthTest
    --tests WebMessageBridgeExtremaduraBatchTest
    --tests WebMessageBridgeHuescaBatchTest
    --tests WebMessageBridgeLaPalmaBatchTest
    --tests WebMessageBridgeLugoBatchTest
    --tests WebMessageBridgeMelillaCancellationTest
    --tests WebMessageProtocolTest
    --tests XuntaCertificateSelectionBridgeAdapterTest
    --tests XuntaOriginSourceTest
    --tests ZamoraProfileCatalogBindingTest
    --tests ZaragozaProfileCatalogBindingTest
    --tests ZeroMatryoshkaNativeAcceptanceTest
  )
  if [[ "$1" == Debug || "$1" == Qa ]]; then
    variant_tests+=(
      --tests ProtocolObservationRecorderTest
      --tests QaOneShotTunnelCredentialProviderTest
    )
  fi
fi
