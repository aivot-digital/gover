package de.aivot.prosuna.backend.core.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.util.ArrayList;
import java.util.List;

@Component
@ConfigurationProperties(prefix = "prosuna.http")
public class HttpServiceProperties {
    private long connectionTimeoutSeconds;
    private long readTimeoutSeconds;
    private DataSize maxResponseSize = DataSize.ofMegabytes(10);
    private List<String> allowedAddresses = new ArrayList<>();
    private List<String> blockedAddresses = new ArrayList<>();

    public long getConnectionTimeoutSeconds() {
        return connectionTimeoutSeconds;
    }

    public void setConnectionTimeoutSeconds(long connectionTimeoutSeconds) {
        this.connectionTimeoutSeconds = connectionTimeoutSeconds;
    }

    public long getReadTimeoutSeconds() {
        return readTimeoutSeconds;
    }

    public void setReadTimeoutSeconds(long readTimeoutSeconds) {
        this.readTimeoutSeconds = readTimeoutSeconds;
    }

    /**
     * The largest response the HTTP process element reads into memory, unless the response is stored as a file.
     */
    public DataSize getMaxResponseSize() {
        return maxResponseSize;
    }

    public void setMaxResponseSize(DataSize maxResponseSize) {
        this.maxResponseSize = maxResponseSize;
    }

    /**
     * IP addresses or CIDR ranges that process authors may call although they are blocked by default, such as the
     * loopback address of a local test system.
     */
    public List<String> getAllowedAddresses() {
        return allowedAddresses;
    }

    public void setAllowedAddresses(List<String> allowedAddresses) {
        this.allowedAddresses = allowedAddresses;
    }

    /**
     * IP addresses or CIDR ranges that process authors may not call in addition to the default ones, such as the
     * private network of the installation. They win over {@link #getAllowedAddresses()}.
     */
    public List<String> getBlockedAddresses() {
        return blockedAddresses;
    }

    public void setBlockedAddresses(List<String> blockedAddresses) {
        this.blockedAddresses = blockedAddresses;
    }
}
