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
  variant_tests=(
    --tests ApplicationIdentityContractTest
    --tests BrowserBatchSecurityRegressionTest
    --tests BrowserProfileSecurityRegressionTest
    --tests BrowserSecurityRegressionTest
    --tests BrowserAddressResourcesTest
    --tests BuildVariantSecureTunnelRuntimeFactoryTest
    --tests CatalogLocationSecurityTest
    --tests LocalizedResourcesTest
    --tests MainActivityCatalogStartupTest
    --tests MainActivityConfigurationContractTest
    --tests MainActivityHardeningTest
    --tests ManifestIpcHardeningTest
    --tests RuntimeProfilePolicyTest
    --tests RuntimeProfileScopeTest
    --tests SecureTunnelBuildConfigurationTest
    --tests SiteProfileCatalogResourceTest
    --tests SmartUploadAssistantSheetTest
    --tests SmartUploadCameraTest
    --tests SmartUploadChooserTest
    --tests SmartUploadReviewSheetTest
    --tests TrustedJuntaWebViewTest
    --tests VisualResourceContractTest
  )
  if [[ "$1" == Debug || "$1" == Qa ]]; then
    variant_tests+=(
      --tests ProtocolObservationRecorderTest
      --tests QaOneShotTunnelCredentialProviderTest
    )
  fi
fi
