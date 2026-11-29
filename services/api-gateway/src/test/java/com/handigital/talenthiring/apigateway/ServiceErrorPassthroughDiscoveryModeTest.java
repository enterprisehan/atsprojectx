package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.DiscoveryMode;

/** {@link ServiceErrorPassthroughIntegrationTest}, with every Java route resolved through Eureka and the allowlist. */
@DiscoveryMode
class ServiceErrorPassthroughDiscoveryModeTest extends ServiceErrorPassthroughIntegrationTest {
}
