package de.hbt.salat.order.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.quality.Strictness.LENIENT;
import static org.springframework.test.util.ReflectionTestUtils.setField;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.springframework.context.support.MessageSourceAccessor;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import de.hbt.salat.common.SalatProperties;
import de.hbt.salat.common.test.FixedClock;
import de.hbt.salat.common.viewhelper.ErrorCodeViewHelper;
import de.hbt.salat.common.viewhelper.FilterHintViewHelper;
import de.hbt.salat.common.viewhelper.NoticeViewHelper;
import de.hbt.salat.common.web.ListLimits;
import de.hbt.salat.customer.domain.Customer;
import de.hbt.salat.customer.service.CustomerService;
import de.hbt.salat.employee.domain.Employee;
import de.hbt.salat.employee.domain.Employeecontract;
import de.hbt.salat.employee.service.EmployeecontractService;
import de.hbt.salat.order.domain.Customerorder;
import de.hbt.salat.order.domain.SearchHits;
import de.hbt.salat.order.service.CustomerorderService;
import de.hbt.salat.order.service.EmployeeorderService;
import de.hbt.salat.order.service.OrderTagService;
import de.hbt.salat.order.service.SpecialOrders;
import de.hbt.salat.order.service.SuborderService;

/**
 * The order select that follows the chosen customer (#1609) offers what the lists filter by (#1536): the orders the
 * customer placed itself and the ones it placed as intermediary for an end customer.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = LENIENT)
@DisplayNameGeneration(ReplaceUnderscores.class)
@FixedClock("2026-06-25T10:15:30")
class OrderChoiceByCustomerTest {

  private static final long END_CUSTOMER = 3L;
  private static final long INTERMEDIARY = 5L;
  private static final long OTHER_CUSTOMER = 6L;
  /** The end customer's order, placed by the intermediary. */
  private static final long MEDIATED = 7L;
  /** The intermediary's own order. */
  private static final long OWN = 8L;
  private static final long FOREIGN = 9L;
  private static final long CONTRACT_ID = 11L;

  @Mock private CustomerorderService customerorderService;
  @Mock private SuborderService suborderService;
  @Mock private EmployeeorderService employeeorderService;
  @Mock private EmployeecontractService employeecontractService;
  @Mock private CustomerService customerService;

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    var messages = new MessageSourceAccessor(new StaticMessageSource(), Locale.GERMANY);
    var listLimits = new ListLimits(new SalatProperties());
    var suborders = new SuborderController(suborderService, customerorderService, customerService, messages,
        new ErrorCodeViewHelper(messages), mock(FilterHintViewHelper.class), mock(NoticeViewHelper.class),
        mock(SpecialOrders.class), listLimits, mock(OrderTagService.class));
    var employeeorders = new EmployeeorderController(employeeorderService, customerService, employeecontractService,
        customerorderService, suborderService, messages, new ErrorCodeViewHelper(messages),
        mock(FilterHintViewHelper.class), listLimits);
    mockMvc = MockMvcBuilders.standaloneSetup(suborders, employeeorders).build();

    var endCustomer = customer(END_CUSTOMER);
    var intermediary = customer(INTERMEDIARY);
    var mediated = order(MEDIATED, "a-mediated", endCustomer);
    mediated.setIntermediary(intermediary);
    var orders = List.of(mediated, order(OWN, "b-own", intermediary),
        order(FOREIGN, "c-foreign", customer(OTHER_CUSTOMER)));
    when(customerorderService.getVisibleCustomerorders()).thenReturn(orders);
    orders.forEach(co -> when(customerorderService.getCustomerorderById(co.getId())).thenReturn(co));
    when(customerService.getSelectableCustomers(any())).thenReturn(List.of(endCustomer, intermediary));
    when(suborderService.searchSuborders(any(), any(), any(), any(), any(), any(), anyInt()))
        .thenReturn(SearchHits.none());
    var contract = contract();
    when(employeecontractService.getVisibleEmployeeContracts()).thenReturn(List.of(contract));
    when(employeecontractService.getEmployeecontractById(CONTRACT_ID)).thenReturn(contract);
  }

  @Test
  void the_suborder_list_offers_an_intermediary_its_own_and_its_mediated_orders() throws Exception {
    assertThat(ids(get("/orders/suborders").param("fCustomerId", String.valueOf(INTERMEDIARY)),
        "visibleCustomerOrders")).containsExactly(MEDIATED, OWN);
  }

  @Test
  void the_suborder_list_offers_an_end_customer_its_orders_mediated_ones_included() throws Exception {
    assertThat(ids(get("/orders/suborders").param("fCustomerId", String.valueOf(END_CUSTOMER)),
        "visibleCustomerOrders")).containsExactly(MEDIATED);
  }

  @Test
  void the_suborder_list_without_a_customer_offers_every_order() throws Exception {
    assertThat(ids(get("/orders/suborders"), "visibleCustomerOrders")).containsExactly(MEDIATED, OWN, FOREIGN);
  }

  @Test
  void the_suborder_form_offers_an_intermediary_its_own_and_its_mediated_orders() throws Exception {
    assertThat(ids(post("/orders/suborders/change-customer").param("customerId", String.valueOf(INTERMEDIARY)),
        "customerorders")).containsExactly(MEDIATED, OWN);
  }

  @Test
  void the_suborder_form_offers_an_end_customer_its_orders_mediated_ones_included() throws Exception {
    assertThat(ids(post("/orders/suborders/change-customer").param("customerId", String.valueOf(END_CUSTOMER)),
        "customerorders")).containsExactly(MEDIATED);
  }

  @Test
  void the_employee_order_form_offers_an_intermediary_its_own_and_its_mediated_orders() throws Exception {
    assertThat(ids(post("/orders/employeeorders/change-customer")
        .param("employeeContractId", String.valueOf(CONTRACT_ID))
        .param("customerId", String.valueOf(INTERMEDIARY)), "orders")).containsExactly(MEDIATED, OWN);
  }

  @Test
  void the_employee_order_form_offers_an_end_customer_its_orders_mediated_ones_included() throws Exception {
    assertThat(ids(post("/orders/employeeorders/change-customer")
        .param("employeeContractId", String.valueOf(CONTRACT_ID))
        .param("customerId", String.valueOf(END_CUSTOMER)), "orders")).containsExactly(MEDIATED);
  }

  @Test
  void the_employee_order_form_opened_for_an_intermediary_offers_its_mediated_orders() throws Exception {
    assertThat(ids(get("/orders/employeeorders/create")
        .param("fEmployeeOrderEmployeeContractId", String.valueOf(CONTRACT_ID))
        .param("fCustomerId", String.valueOf(INTERMEDIARY)), "orders")).containsExactly(MEDIATED, OWN);
  }

  private List<Long> ids(MockHttpServletRequestBuilder request, String attribute) throws Exception {
    var orders = (List<?>) mockMvc.perform(request).andReturn().getModelAndView().getModel().get(attribute);
    return orders.stream().map(co -> ((Customerorder) co).getId()).toList();
  }

  private static Customer customer(long id) {
    var customer = new Customer();
    setField(customer, "id", id);
    customer.setShortname("c" + id);
    return customer;
  }

  private static Customerorder order(long id, String sign, Customer customer) {
    var order = new Customerorder();
    setField(order, "id", id);
    order.setSign(sign);
    order.setCustomer(customer);
    order.setFromDate(LocalDate.parse("2026-01-01"));
    return order;
  }

  private static Employeecontract contract() {
    var employee = new Employee();
    employee.setLastname("Person A");
    var contract = new Employeecontract();
    setField(contract, "id", CONTRACT_ID);
    contract.setEmployee(employee);
    contract.setValidFrom(LocalDate.parse("2026-01-01"));
    return contract;
  }
}
