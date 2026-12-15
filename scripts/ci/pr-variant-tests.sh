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
  # If variants ever package their own raw resources or assets, even indirect
  # consumers (e.g. catalog binding tests) no longer share identical inputs.
  for overlay in app/src/{debug,qa,optimized,release}/{assets,res/raw*,res/xml*}; do
    if [[ -e "$overlay" || -L "$overlay" ]]; then
      echo "Variant resource overlay: running the complete unit suite." >&2
      return 0
    fi
  done
  variant_tests=(
    --tests AfirmaJavascriptShimAssemblerTest
    --tests AfirmaJavascriptShimFragmentTest
    --tests ApplicationIdentityContractTest
    --tests BrowserAddressResourcesTest
    --tests BrowserBatchSecurityRegressionTest
    --tests BrowserProfileSecurityRegressionTest
    --tests BrowserSecurityRegressionTest
    --tests BuildVariantSecureTunnelRuntimeFactoryTest
    --tests CatalogBrowserHardeningTest
    --tests CatalogGoldenIntentTest
    --tests CatalogLocationSecurityTest
    --tests LegalInformationDialogTest
    --tests LocalizedResourcesTest
    --tests MainActivityCatalogStartupTest
    --tests MainActivityConfigurationContractTest
    --tests MainActivityHardeningTest
    --tests ManifestIpcHardeningTest
    --tests PdfAFontUseTest
    --tests PublicPortalCatalogParserTest
    --tests RuntimeProfilePolicyTest
    --tests RuntimeProfileScopeTest
    --tests SecureTunnelBuildConfigurationTest
    --tests SiteProfileCatalogResourceTest
    --tests SmartUploadAssistantSheetTest
    --tests SmartUploadCameraTest
    --tests SmartUploadChooserTest
    --tests SmartUploadReviewSheetTest
    --tests SpainRegionResolverAndPrefsPropertyTest
    --tests StaticBridgeJavascriptCacheTest
    --tests TrustedJuntaWebViewTest
    --tests VisualResourceContractTest
    --tests Wave13CertErrorAndDialogsTest
  )
  if [[ "$1" == Debug || "$1" == Qa ]]; then
    variant_tests+=(
      --tests ProtocolObservationRecorderTest
      --tests QaOneShotTunnelCredentialProviderTest
    )
  fi
fi
