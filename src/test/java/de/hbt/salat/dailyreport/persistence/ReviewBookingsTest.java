package de.hbt.salat.dailyreport.persistence;

import static de.hbt.salat.testutils.CustomerTestUtils.uniqueShortname;
import static de.hbt.salat.testutils.ReferencedayTestUtils.referenceday;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.Mockito.when;

import de.hbt.salat.auth.domain.AuthorizedUser;
import de.hbt.salat.auth.persistence.AuthorizedUserAuditorAware;
import de.hbt.salat.common.GlobalConstants;
import de.hbt.salat.customer.domain.Customer;
import de.hbt.salat.dailyreport.domain.CompanyBookingFigures;
import de.hbt.salat.dailyreport.domain.ReviewBooking;
import de.hbt.salat.dailyreport.domain.Timereport;
import de.hbt.salat.employee.domain.Employee;
import de.hbt.salat.employee.domain.Employeecontract;
import de.hbt.salat.order.domain.Customerorder;
import de.hbt.salat.order.domain.Employeeorder;
import de.hbt.salat.order.domain.OrderType;
import de.hbt.salat.order.domain.Suborder;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The year review reads the bookings of a person as values, over all their contracts (#1626). */
@DataJpaTest
@Import(AuthorizedUserAuditorAware.class)
@DisplayNameGeneration(ReplaceUnderscores.class)
class ReviewBookingsTest {

  private static final LocalDate FROM = LocalDate.parse("2026-01-01");
  private static final LocalDate UNTIL = LocalDate.parse("2026-12-31");

  @Autowired
  private TimereportRepository repository;

  @Autowired
  private TestEntityManager entityManager;

  @MockitoBean
  private AuthorizedUser authorizedUser;

  private Employee employee;
  private Customerorder project;
  private Customerorder absence;

  @BeforeEach
  void setUp() {
    when(authorizedUser.isAuthenticated()).thenReturn(true);
    when(authorizedUser.getLoginSign()).thenReturn("test");
    employee = employee("aa");
    project = customerorder("a100", "ABC", null);
    absence = customerorder("URLAUB", "HBT", OrderType.KRANK_URLAUB_ABWESEND);
  }

  @Test
  void a_booking_carries_the_order_tree_the_effective_order_type_and_the_contract_working_time() {
    var contract = contract(employee, "2020-01-01", null, Duration.ofHours(8));
    var work = employeeorder(contract, suborder(project, "01", null));
    var standby = employeeorder(contract, suborder(project, "RB", OrderType.BEREITSCHAFT));
    var vacation = employeeorder(contract, suborder(absence, "2026", null));
    book(work, "2026-03-02", Duration.ofMinutes(90), "Review");
    book(standby, "2026-03-03", Duration.ofHours(1), "");
    book(vacation, "2026-03-04", Duration.ofHours(8), "");

    var bookings = repository.findReviewBookingsOfEmployeeBetween(employee.getId(), FROM, UNTIL);

    assertThat(bookings).extracting(ReviewBooking::day, ReviewBooking::customerorderSign, ReviewBooking::suborderId,
            ReviewBooking::orderType, ReviewBooking::taskdescription, ReviewBooking::dailyWorkingTime)
        .containsExactly(
            tuple(LocalDate.parse("2026-03-02"), "a100", work.getSuborder().getId(), null, "Review", Duration.ofHours(8)),
            tuple(LocalDate.parse("2026-03-03"), "a100", standby.getSuborder().getId(), OrderType.BEREITSCHAFT, "",
                Duration.ofHours(8)),
            tuple(LocalDate.parse("2026-03-04"), "URLAUB", vacation.getSuborder().getId(), OrderType.KRANK_URLAUB_ABWESEND,
                "", Duration.ofHours(8)));
    assertThat(bookings.getFirst().customerorderId()).isEqualTo(project.getId());
    assertThat(bookings.getFirst().customerId()).isEqualTo(project.getCustomer().getId());
    assertThat(bookings.getFirst().customerShortname()).isEqualTo(project.getCustomer().getShortname());
    assertThat(bookings.getFirst().created()).isNotNull();
  }

  @Test
  void the_bookings_of_every_contract_of_the_person_come_in_the_year_and_nobody_elses() {
    var first = contract(employee, "2020-01-01", "2026-06-30", Duration.ofHours(8));
    var second = contract(employee, "2026-07-01", null, Duration.ofHours(6));
    var other = contract(employee("bb"), "2020-01-01", null, Duration.ofHours(8));
    var suborder = suborder(project, "01", null);
    book(employeeorder(first, suborder), "2026-05-04", Duration.ofHours(1), "");
    book(employeeorder(second, suborder), "2026-08-04", Duration.ofHours(1), "");
    book(employeeorder(other, suborder), "2026-08-05", Duration.ofHours(1), "");
    book(employeeorder(first, suborder), "2025-12-31", Duration.ofHours(1), "");
    book(employeeorder(second, suborder), "2026-09-01", Duration.ofHours(1), "").setDeleted(true);
    entityManager.flush();

    assertThat(repository.findReviewBookingsOfEmployeeBetween(employee.getId(), FROM, UNTIL))
        .extracting(ReviewBooking::day, ReviewBooking::dailyWorkingTime)
        .containsExactly(tuple(LocalDate.parse("2026-05-04"), Duration.ofHours(8)),
            tuple(LocalDate.parse("2026-08-04"), Duration.ofHours(6)));
  }

  @Test
  void the_company_figures_sum_over_everybody_on_standard_orders_in_the_year() {
    var mine = contract(employee, "2020-01-01", null, Duration.ofHours(8));
    var other = contract(employee("bb"), "2020-01-01", null, Duration.ofHours(8));
    var work = suborder(project, "01", null);
    var second = suborder(customerorder("b200", "DEF", null), "01", null);
    book(employeeorder(mine, work), "2026-03-02", Duration.ofHours(1), "abcd");
    book(employeeorder(mine, second), "2026-03-03", Duration.ofHours(1), "ef");
    book(employeeorder(other, work), "2026-03-04", Duration.ofHours(1), "");
    book(employeeorder(other, suborder(absence, "2026", null)), "2026-03-05", Duration.ofHours(8), "Urlaub");
    book(employeeorder(other, work), "2025-03-04", Duration.ofHours(1), "alt");

    assertThat(repository.getCompanyBookingFiguresBetween(FROM, UNTIL))
        .isEqualTo(new CompanyBookingFigures(3, 2, 2, 6));
  }

  @Test
  void the_ticket_references_come_one_per_booking_and_reference() {
    var contract = contract(employee, "2020-01-01", null, Duration.ofHours(8));
    var work = employeeorder(contract, suborder(project, "01", null));
    book(work, "2026-03-02", Duration.ofHours(1), "a").setTicketReferences(List.of("ABC-12", "ABC-13"));
    book(work, "2026-03-03", Duration.ofHours(1), "b").setTicketReferences(List.of("ABC-12"));
    book(work, "2025-03-03", Duration.ofHours(1), "c").setTicketReferences(List.of("ABC-99"));
    entityManager.flush();

    assertThat(repository.findTicketReferencesOfEmployeeBetween(employee.getId(), FROM, UNTIL))
        .containsExactlyInAnyOrder("ABC-12", "ABC-13", "ABC-12");
  }

  private Timereport book(Employeeorder employeeorder, String day, Duration duration, String taskdescription) {
    var timereport = new Timereport();
    timereport.setEmployeeorder(employeeorder);
    timereport.setReferenceday(referenceday(entityManager, LocalDate.parse(day)));
    timereport.setDuration(duration);
    timereport.setStatus(GlobalConstants.TIMEREPORT_STATUS_OPEN);
    timereport.setTaskdescription(taskdescription);
    entityManager.persist(timereport);
    entityManager.flush();
    return timereport;
  }

  private Employeeorder employeeorder(Employeecontract contract, Suborder suborder) {
    var employeeorder = new Employeeorder();
    employeeorder.setSuborder(suborder);
    employeeorder.setEmployeecontract(contract);
    employeeorder.setFromDate(contract.getValidFrom());
    return entityManager.persist(employeeorder);
  }

  private Suborder suborder(Customerorder customerorder, String sign, OrderType orderType) {
    var suborder = new Suborder();
    suborder.setCustomerorder(customerorder);
    suborder.setSign(sign);
    suborder.setDescription(sign);
    suborder.setShortdescription(sign);
    suborder.setInvoice(GlobalConstants.INVOICE_YES);
    suborder.setFromDate(LocalDate.parse("2020-01-01"));
    suborder.setDebithours(Duration.ZERO);
    suborder.setHide(false);
    suborder.setOrderType(orderType);
    return entityManager.persist(suborder);
  }

  private Customerorder customerorder(String sign, String customerShortname, OrderType orderType) {
    var customer = new Customer();
    customer.setName("Kunde " + customerShortname);
    customer.setShortname(uniqueShortname(customerShortname));
    customer.setAddress("Teststraße 1");
    entityManager.persist(customer);

    var customerorder = new Customerorder();
    customerorder.setCustomer(customer);
    customerorder.setSign(sign);
    customerorder.setDescription(sign);
    customerorder.setFromDate(LocalDate.parse("2020-01-01"));
    customerorder.setDebithours(Duration.ZERO);
    customerorder.setHide(false);
    customerorder.setOrderType(orderType);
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

  private Employeecontract contract(Employee employee, String from, String until, Duration dailyWorkingTime) {
    var contract = new Employeecontract();
    contract.setEmployee(employee);
    contract.setValidFrom(LocalDate.parse(from));
    contract.setValidUntil(until == null ? null : LocalDate.parse(until));
    contract.setDailyWorkingTime(dailyWorkingTime);
    contract.setFreelancer(false);
    contract.setHide(false);
    return entityManager.persist(contract);
  }
}
