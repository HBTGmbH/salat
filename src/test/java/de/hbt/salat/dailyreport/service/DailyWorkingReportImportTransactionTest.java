package de.hbt.salat.dailyreport.service;

import static de.hbt.salat.testutils.CustomerTestUtils.uniqueShortname;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.web.context.request.RequestContextHolder.resetRequestAttributes;
import static org.springframework.web.context.request.RequestContextHolder.setRequestAttributes;
import static de.hbt.salat.dailyreport.domain.Workingday.WorkingDayType.WORKED;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import de.hbt.salat.auth.domain.SalatUser;
import de.hbt.salat.auth.persistence.SalatUserRepository;
import de.hbt.salat.common.GlobalConstants;
import de.hbt.salat.common.scheduling.SchedulerRequestAttributes;
import de.hbt.salat.customer.domain.Customer;
import de.hbt.salat.customer.persistence.CustomerRepository;
import de.hbt.salat.dailyreport.domain.Workingday;
import de.hbt.salat.dailyreport.persistence.TimereportRepository;
import de.hbt.salat.dailyreport.persistence.WorkingdayRepository;
import de.hbt.salat.dailyreport.rest.DailyReportData;
import de.hbt.salat.dailyreport.rest.DailyWorkingReportData;
import de.hbt.salat.employee.domain.Employee;
import de.hbt.salat.employee.domain.Employeecontract;
import de.hbt.salat.employee.persistence.EmployeeRepository;
import de.hbt.salat.employee.persistence.EmployeecontractRepository;
import de.hbt.salat.order.domain.Customerorder;
import de.hbt.salat.order.domain.Employeeorder;
import de.hbt.salat.order.domain.OrderType;
import de.hbt.salat.order.domain.Suborder;
import de.hbt.salat.order.persistence.CustomerorderRepository;
import de.hbt.salat.order.persistence.EmployeeorderRepository;
import de.hbt.salat.order.persistence.SuborderRepository;

/**
 * The import on a day without a working day (#1596): the working day of the file and its bookings in one go.
 *
 * <p>Against real transactions with a snapshot, as MySQL's {@code REPEATABLE READ} takes one: a transaction sees
 * nothing another one commits after its first read. That is how the import failed in production — it had read the
 * day (none), the working day was then created in a transaction of its own (#1111), and the check of the booking in
 * the import's transaction did not find it ({@code TR-0024}). H2's default {@code READ COMMITTED} would show the row
 * and hide the fault, hence {@code SNAPSHOT} on every connection of this context.
 *
 * <p>Its own H2 database: a second application context with {@code ddl-auto: create} would recreate the shared one.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:salat-1596;DB_CLOSE_DELAY=-1;DATABASE_TO_UPPER=false;MODE=MySQL;NON_KEYWORDS=YEAR",
    "spring.datasource.hikari.connection-init-sql=SET SESSION CHARACTERISTICS AS TRANSACTION ISOLATION LEVEL SNAPSHOT"
})
@DisplayNameGeneration(ReplaceUnderscores.class)
class DailyWorkingReportImportTransactionTest {

  /** A Tuesday. */
  private static final LocalDate DAY = LocalDate.of(2026, 3, 17);
  private static final AtomicInteger PERSONS = new AtomicInteger();

  @Autowired
  private DailyWorkingReportService dailyWorkingReportService;
  @Autowired
  private WorkingdayRepository workingdayRepository;
  @Autowired
  private TimereportRepository timereportRepository;
  @Autowired
  private SalatUserRepository salatUserRepository;
  @Autowired
  private EmployeeRepository employeeRepository;
  @Autowired
  private EmployeecontractRepository employeecontractRepository;
  @Autowired
  private CustomerRepository customerRepository;
  @Autowired
  private CustomerorderRepository customerorderRepository;
  @Autowired
  private SuborderRepository suborderRepository;
  @Autowired
  private EmployeeorderRepository employeeorderRepository;

  private Employeecontract contract;
  private Employeeorder employeeorder;

  @BeforeEach
  void seedContractAndLogInAsItsEmployee() {
    // ADR-0006: without a request there is no request-scoped bean; the stand-in for jobs provides one
    setRequestAttributes(new SchedulerRequestAttributes());
    contract = contract();
    employeeorder = employeeorder();
    SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken(contract.getEmployee().getSign(), "N/A", List.of()));
  }

  @AfterEach
  void logOutAndUnbind() {
    SecurityContextHolder.clearContext();
    resetRequestAttributes();
  }

  @Test
  void a_day_without_a_working_day_is_imported_with_its_working_day_and_its_bookings() {
    dailyWorkingReportService.updateReports(List.of(day(LocalTime.of(8, 0), 1)), contract.getEmployee());

    assertThat(storedWorkingday().getStartTime()).isEqualTo(LocalTime.of(8, 0));
    assertThat(bookingsOfTheDay()).isEqualTo(1);
  }

  /** The bookings are checked against the start the file gives, also where it changes the start of a stored day. */
  @Test
  void the_bookings_are_checked_against_the_start_of_the_file_on_a_stored_day() {
    var stored = new Workingday();
    stored.setEmployeecontract(contract);
    stored.setRefday(DAY);
    stored.setType(WORKED);
    stored.setStartTime(LocalTime.MIDNIGHT);
    stored.setBreakLength(Duration.ZERO);
    workingdayRepository.save(stored);

    dailyWorkingReportService.updateReports(List.of(day(LocalTime.of(9, 30), 1)), contract.getEmployee());

    assertThat(storedWorkingday().getStartTime()).isEqualTo(LocalTime.of(9, 30));
    assertThat(bookingsOfTheDay()).isEqualTo(1);
  }

  /**
   * A booking that fails takes no booking of the file with it into the database; the working day of the file is
   * written before the bookings and stays.
   */
  @Test
  void a_failing_booking_stores_no_booking_of_the_file() {
    var report = day(LocalTime.of(8, 0), 1);
    var failing = report.toBuilder().dailyReports(List.of(
        report.getDailyReports().getFirst(),
        booking(Duration.ofHours(30)))).build();

    assertThatThrownBy(() -> dailyWorkingReportService.updateReports(List.of(failing), contract.getEmployee()))
        .isNotNull();

    assertThat(bookingsOfTheDay()).isZero();
    assertThat(storedWorkingday().getStartTime()).isEqualTo(LocalTime.of(8, 0));
  }

  private DailyWorkingReportData day(LocalTime start, int bookings) {
    return DailyWorkingReportData.builder()
        .date(DAY)
        .type(WORKED)
        .startTime(start)
        .breakDuration(Duration.ofMinutes(30))
        .dailyReports(IntStream.range(0, bookings)
            .mapToObj(i -> booking(Duration.ofHours(1).plusMinutes(i)))
            .toList())
        .build();
  }

  private DailyReportData booking(Duration duration) {
    return DailyReportData.builder()
        .date(DAY.toString())
        .employeeorderId(employeeorder.getId())
        .duration(duration)
        .comment("Arbeit")
        .build();
  }

  private Workingday storedWorkingday() {
    return workingdayRepository.findByRefdayAndEmployeecontractId(DAY, contract.getId()).orElseThrow();
  }

  private long bookingsOfTheDay() {
    return timereportRepository.findAllByEmployeecontractIdAndReferencedayRefdate(contract.getId(), DAY).size();
  }

  private Employeeorder employeeorder() {
    var sign = "IMP" + PERSONS.incrementAndGet();
    var validFrom = DAY.minusYears(1);

    var customer = new Customer();
    customer.setName("Testkunde");
    customer.setShortname(uniqueShortname("TK"));
    customer.setAddress("Teststraße 1");
    customer = customerRepository.save(customer);

    var customerorder = new Customerorder();
    customerorder.setCustomer(customer);
    customerorder.setSign(sign);
    customerorder.setDescription(sign);
    customerorder.setFromDate(validFrom);
    customerorder.setDebithours(Duration.ZERO);
    customerorder.setOrderType(OrderType.STANDARD);
    customerorder.setHide(false);
    customerorder.setRespEmpHbtContract(contract.getEmployee());
    customerorder = customerorderRepository.save(customerorder);

    var suborder = new Suborder();
    suborder.setCustomerorder(customerorder);
    suborder.setSign(sign);
    suborder.setDescription(sign);
    suborder.setShortdescription(sign);
    suborder.setInvoice(GlobalConstants.INVOICE_YES);
    suborder.setFromDate(validFrom);
    suborder.setDebithours(Duration.ZERO);
    suborder.setHide(false);
    suborder = suborderRepository.save(suborder);

    var order = new Employeeorder();
    order.setSuborder(suborder);
    order.setEmployeecontract(contract);
    order.setFromDate(validFrom);
    return employeeorderRepository.save(order);
  }

  /** A new person with status MA and this one contract, eight hours a day. */
  private Employeecontract contract() {
    var sign = "im" + PERSONS.incrementAndGet();

    var salatUser = new SalatUser();
    salatUser.setLoginname(sign);
    salatUser.setStatus(GlobalConstants.EMPLOYEE_STATUS_MA);
    salatUser = salatUserRepository.save(salatUser);

    var employee = new Employee();
    employee.setSign(sign);
    employee.setFirstname("Vorname");
    employee.setLastname(sign);
    employee.setGender(GlobalConstants.GENDER_FEMALE);
    employee.setSalatUser(salatUser);
    employee = employeeRepository.save(employee);

    var employeecontract = new Employeecontract();
    employeecontract.setEmployee(employee);
    employeecontract.setValidFrom(LocalDate.of(2000, 1, 1));
    employeecontract.setDailyWorkingTime(Duration.ofHours(8));
    return employeecontractRepository.save(employeecontract);
  }
}
