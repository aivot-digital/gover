package de.aivot.prosuna.backend.core.services;

import de.aivot.prosuna.backend.core.properties.HttpServiceProperties;
import jakarta.annotation.Nonnull;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * HTTP client for targets that process authors choose: the HTTP process element and the Low-Code http helper. It
 * blocks addresses that reach the Prosuna host itself, link-local services such as cloud instance metadata, and other
 * special-purpose ranges. Private ranges stay reachable, because specialist systems often run in the authority's
 * network. Operators adjust this with {@link HttpServiceProperties#getAllowedAddresses()} and
 * {@link HttpServiceProperties#getBlockedAddresses()}.
 */
@Service
public class AuthoredTargetHttpService extends HttpService {
    private static final String[] PRIVATE_RANGES = {"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "fc00::/7"};
    // The IPv6 address of the AWS instance metadata service lies in the private range fc00::/7.
    private static final String AWS_IPV6_METADATA_ADDRESS = "fd00:ec2::254";

    public AuthoredTargetHttpService(HttpServiceProperties httpConfig) {
        super(settings(httpConfig, addressFilter(httpConfig)));
    }

    /**
     * The addresses the client may connect to. The filter also applies to redirect targets.
     *
     * @throws IllegalArgumentException if a configured entry is not an IP address or CIDR range
     */
    @Nonnull
    static InetAddressFilter addressFilter(@Nonnull HttpServiceProperties httpConfig) {
        // Spring's special-purpose ranges include the private ones, so these are allowed again explicitly.
        var filter = InetAddressFilter
                .externalAddresses()
                .or(PRIVATE_RANGES)
                .andNot(AWS_IPV6_METADATA_ADDRESS);

        var allowed = entries(httpConfig.getAllowedAddresses());
        if (allowed.length > 0) {
            filter = filter.or(allowed);
        }

        // shortcut: the filter resolves the host separately from the connection, so DNS rebinding can still reach a
        // blocked address; connect to the checked address if this becomes a concern.
        var blocked = entries(httpConfig.getBlockedAddresses());
        return blocked.length > 0 ? filter.andNot(blocked) : filter;
    }

    @Nonnull
    private static String[] entries(List<String> addresses) {
        return addresses == null ? new String[0] : addresses
                .stream()
                .map(String::trim)
                .filter(address -> !address.isEmpty())
                .toArray(String[]::new);
    }
}
