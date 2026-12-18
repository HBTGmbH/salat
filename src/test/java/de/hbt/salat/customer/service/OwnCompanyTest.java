package de.hbt.salat.customer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.hbt.salat.common.SalatProperties;
import de.hbt.salat.customer.domain.Customer;
import de.hbt.salat.customer.persistence.CustomerRepository;
import java.util.Optional;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** The company's own customer, named by short name and answered by id (#1626). */
@DisplayNameGeneration(ReplaceUnderscores.class)
class OwnCompanyTest {

  private final CustomerRepository repository = mock(CustomerRepository.class);

  @Test
  void the_short_name_is_resolved_into_the_id_at_start() {
    var customer = new Customer();
    ReflectionTestUtils.setField(customer, "id", 42L);
    when(repository.findByShortname("HBT")).thenReturn(Optional.of(customer));
    var ownCompany = ownCompany(" HBT ");

    ownCompany.resolve();

    assertThat(ownCompany.getOwnCustomerId()).isEqualTo(42L);
    assertThat(ownCompany.isOwnCustomer(42L)).isTrue();
    assertThat(ownCompany.isOwnCustomer(43L)).isFalse();
  }

  @Test
  void an_empty_setting_switches_the_role_off_and_an_unknown_short_name_stops_the_start() {
    var off = ownCompany("");
    off.resolve();
    assertThat(off.getOwnCustomerId()).isNull();
    assertThat(off.isOwnCustomer(42L)).isFalse();

    when(repository.findByShortname("XYZ")).thenReturn(Optional.empty());
    assertThatThrownBy(() -> ownCompany("XYZ").resolve()).isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("XYZ");
  }

  private OwnCompany ownCompany(String shortname) {
    var properties = new SalatProperties();
    properties.getCompany().setCustomerShortname(shortname);
    return new OwnCompany(properties, repository);
  }
}
