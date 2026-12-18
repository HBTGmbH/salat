package de.hbt.salat.customer.service;

import de.hbt.salat.auth.domain.Authorized;
import de.hbt.salat.common.SalatProperties;
import de.hbt.salat.customer.persistence.CustomerRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The company itself as a customer (#1626): the one the internal orders run on, named by short name
 * in {@code application.yaml} ({@code salat.company.customer-shortname}) and resolved into its id at
 * start - the pattern of {@code SpecialOrders}. Whoever counts customers asks here whether one of
 * them is the company itself; an empty setting switches the role off, and nobody is the company.
 */
@Slf4j
@Service
@RequiredArgsConstructor
// Which customer is the company is configuration, not person data, and it is resolved at start,
// before anybody is logged in — every caller may ask.
@Authorized(permitAll = true)
public class OwnCompany {

  private final SalatProperties properties;
  private final CustomerRepository customerRepository;

  private volatile Long ownCustomerId;

  /**
   * Resolves the configured short name into the id. Runs once at start; a test that creates the
   * customer after the start sets the property and calls it again.
   *
   * @throws IllegalStateException when the short name names no customer
   */
  @EventListener(ApplicationReadyEvent.class)
  @Transactional(readOnly = true)
  public void resolve() {
    var shortname = properties.getCompany().getCustomerShortname();
    shortname = shortname == null || shortname.isBlank() ? null : shortname.trim();
    if (shortname == null) {
      ownCustomerId = null;
      log.info("Own company: no customer configured");
      return;
    }
    var configured = shortname;
    ownCustomerId = customerRepository.findByShortname(configured)
        .orElseThrow(() -> new IllegalStateException(
            "salat.company.customer-shortname: no customer has the short name '" + configured + "'"))
        .getId();
    log.info("Own company: customer {} (id {})", configured, ownCustomerId);
  }

  /** The company's own customer, {@code null} while the role is off. */
  public Long getOwnCustomerId() {
    return ownCustomerId;
  }

  public boolean isOwnCustomer(long customerId) {
    return Objects.equals(ownCustomerId, customerId);
  }
}
