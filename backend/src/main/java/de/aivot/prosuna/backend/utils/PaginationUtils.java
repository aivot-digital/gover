package de.aivot.prosuna.backend.utils;

import jakarta.annotation.Nonnull;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Set;

public class PaginationUtils {
    /**
     * Filter the sorting of a Pageable to only allow certain properties.
     * Remove all other sorting properties.
     * @param pageable The original pageable
     * @param allowedSortProperties The allowed sort properties
     * @return A new pageable with only the allowed sort properties
     */
    public static Pageable filterSorting(@Nonnull Pageable pageable, @Nonnull String ...allowedSortProperties) {
        var allowedSortPropertiesSet = Set.of(allowedSortProperties);

        List<Sort.Order> filteredOrders = pageable
                .getSort()
                .stream()
                .filter(order -> allowedSortPropertiesSet.contains(order.getProperty()))
                .toList();

        Sort filteredSort = Sort.by(filteredOrders);

        return PageRequest.of(
                pageable.getPageNumber(),
                pageable.getPageSize(),
                filteredSort
        );
    }

    /**
     * Order entries that are equal in the requested sorting by a property that is unique within the result.
     * A sorting by a property that several entries share leaves their order open, so that paging through the
     * result could show one entry twice and skip another.
     * @param pageable The original pageable
     * @param uniqueProperty A property that no two entries of the result share
     * @return The pageable itself if its sorting names the property, otherwise a new pageable that sorts by it last
     */
    @Nonnull
    public static Pageable withUniqueOrder(@Nonnull Pageable pageable, @Nonnull String uniqueProperty) {
        if (pageable.getSort().getOrderFor(uniqueProperty) != null) {
            return pageable;
        }

        return PageRequest.of(
                pageable.getPageNumber(),
                pageable.getPageSize(),
                pageable.getSort().and(Sort.by(Sort.Order.asc(uniqueProperty)))
        );
    }
}
