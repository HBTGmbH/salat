package de.hbt.salat.dailyreport.persistence;

import static de.hbt.salat.testutils.CustomerTestUtils.uniqueShortname;
import static de.hbt.salat.testutils.ReferencedayTestUtils.referenceday;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.auth.persistence.AuthorizedUserAuditorAware;
import de.hbt.salat.common.GlobalConstants;
import de.hbt.salat.customer.domain.Customer;
import de.hbt.salat.dailyreport.domain.Timereport;
import de.hbt.salat.employee.domain.Employee;
import de.hbt.salat.employee.domain.Employeecontract;
import de.hbt.salat.order.domain.Customerorder;
import de.hbt.salat.order.domain.Employeeorder;
import de.hbt.salat.order.domain.Suborder;
import java.time.Duration;
import java.time.LocalDate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * A list of bookings brings the days of its bookings along in a few statements, not one statement per day (#1617):
 * „Neue Buchung“ loaded the day of every booking on the suborder one by one, up to more than a thousand times.
 */
@DataJpaTest
@Import(AuthorizedUserAuditorAware.class)
@DisplayNameGeneration(ReplaceUnderscores.class)
class TimereportReferencedayFetchTest {

  private static final LocalDate FIRST_DAY = LocalDate.parse("2026-03-01");

  @Autowired
  private TimereportRepository repository;

  @Autowired
  private TestEntityManager entityManager;

  @MockitoBean
  private AuthorizedUser authorizedUser;

  @BeforeEach
  void setUp() {
    when(authorizedUser.isAuthenticated()).thenReturn(true);
    when(authorizedUser.getLoginSign()).thenReturn("test");
  }

  @Test
  void the_statements_do_not_grow_with_the_number_of_booked_days() {
    var oneDay = employeeorder("aa");
    book(oneDay, FIRST_DAY);
    var twentyDays = employeeorder("bb");
    for (int day = 0; day < 20; day++) {
      book(twentyDays, FIRST_DAY.plusDays(day));
    }

    long forOneDay = statementsToLoadBookingsOf(oneDay);
    long forTwentyDays = statementsToLoadBookingsOf(twentyDays);

    assertThat(forTwentyDays).isEqualTo(forOneDay);
  }

  private long statementsToLoadBookingsOf(Employeeorder employeeorder) {
    entityManager.clear();
    var statistics = statistics();
    statistics.clear();
    var bookings = repository.findAllByEmployeecontractIdAndReferencedayRefdateIsGreaterThanEqual(
        employeeorder.getEmployeecontract().getId(), FIRST_DAY);
    // the days are read, as the callers read them
    assertThat(bookings).allSatisfy(booking -> assertThat(booking.getReferenceday().getRefdate()).isNotNull());
    return statistics.getPrepareStatementCount();
  }

  private Statistics statistics() {
    var statistics = entityManager.getEntityManager().getEntityManagerFactory().unwrap(SessionFactory.class)
        .getStatistics();
    statistics.setStatisticsEnabled(true);
    return statistics;
  }

  private void book(Employeeorder employeeorder, LocalDate day) {
    var timereport = new Timereport();
    timereport.setEmployeeorder(employeeorder);
    timereport.setReferenceday(referenceday(entityManager, day));
    timereport.setDuration(Duration.ofHours(8));
    timereport.setStatus(GlobalConstants.TIMEREPORT_STATUS_OPEN);
    timereport.setTaskdescription("");
    entityManager.persist(timereport);
    entityManager.flush();
  }

  private Employeeorder employeeorder(String sign) {
    var contract = contract(employee(sign));
    var employeeorder = new Employeeorder();
    employeeorder.setSuborder(suborder(customerorder(sign)));
    employeeorder.setEmployeecontract(contract);
    employeeorder.setFromDate(contract.getValidFrom());
    return entityManager.persist(employeeorder);
  }

  private Suborder suborder(Customerorder customerorder) {
    var suborder = new Suborder();
    suborder.setCustomerorder(customerorder);
    suborder.setSign("01");
    suborder.setDescription("01");
    suborder.setShortdescription("01");
    suborder.setInvoice(GlobalConstants.INVOICE_YES);
    suborder.setFromDate(LocalDate.parse("2020-01-01"));
    suborder.setDebithours(Duration.ZERO);
    suborder.setHide(false);
    return entityManager.persist(suborder);
  }

  private Customerorder customerorder(String sign) {
    var customer = new Customer();
    customer.setName("Kunde ABC");
    customer.setShortname(uniqueShortname("ABC"));
    customer.setAddress("Teststraße 1");
    entityManager.persist(customer);

    var customerorder = new Customerorder();
    customerorder.setCustomer(customer);
    customerorder.setSign("a100-" + sign);
    customerorder.setDescription(sign);
    customerorder.setFromDate(LocalDate.parse("2020-01-01"));
    customerorder.setDebithours(Duration.ZERO);
    customerorder.setHide(false);
    return entityManager.persist(customerorder);
  }

  private Employee employee(String sign) {
    var employee = new Employee();
    employee.setSign(sign);
    employee.setFirstname("Vorname");
    employee.setLastname(sign);
    employee.setGender(GlobalConstants.GENDER_FEMALE);
    employee.setHide(false);
    return entityManager.persist(employee);
  }

  private Employeecontract contract(Employee employee) {
    var contract = new Employeecontract();
    contract.setEmployee(employee);
    contract.setValidFrom(LocalDate.parse("2020-01-01"));
    contract.setDailyWorkingTime(Duration.ofHours(8));
    contract.setFreelancer(false);
    contract.setHide(false);
    return entityManager.persist(contract);
  }
}
