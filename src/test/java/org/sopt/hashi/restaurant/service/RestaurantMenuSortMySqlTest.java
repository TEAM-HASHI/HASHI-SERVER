package org.sopt.hashi.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.exchangerate.ExchangeRatePort;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.restaurant.domain.PriceCurrency;
import org.sopt.hashi.restaurant.domain.Restaurant;
import org.sopt.hashi.restaurant.domain.RestaurantGenre;
import org.sopt.hashi.restaurant.domain.RestaurantMenu;
import org.sopt.hashi.restaurant.domain.RestaurantPlaceType;
import org.sopt.hashi.restaurant.domain.RestaurantRepository;
import org.sopt.hashi.restaurant.dto.RestaurantMenuListResponse;
import org.sopt.hashi.restaurant.dto.RestaurantMenuListResponse.RestaurantMenuResponse;
import org.sopt.hashi.shared.storage.FileStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 실제 MySQL 정렬 규칙(utf8mb4_unicode_ci)으로 메뉴 정렬과 커서 경계를 검증한다. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({RestaurantService.class, TimeConfig.class})
@TestPropertySource(properties = {"spring.flyway.enabled=true", "spring.jpa.hibernate.ddl-auto=validate"})
class RestaurantMenuSortMySqlTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Autowired RestaurantService service;
    @Autowired RestaurantRepository repository;
    @Autowired EntityManager em;
    @MockitoBean ExchangeRatePort exchangeRates;
    @MockitoBean FileStorage fileStorage;
    @MockitoBean MediaPort mediaPort;
    @MockitoBean RestaurantLocationService locationService;

    @BeforeEach
    void setUp() {
        given(exchangeRates.current()).willReturn(Optional.of(new ExchangeRatePort.Quote(
                LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 4), new BigDecimal("912.34"))));
    }

    @Test
    void 대표메뉴_먼저_그룹별_가나다순_같은이름은_ID_내림차순으로_모든_페이지_경계를_이어간다() {
        Restaurant restaurant = restaurant();
        Long generalDa = menu(restaurant, "다 일반", false);
        Long mainNa = menu(restaurant, "나 대표", true);
        Long generalGaOld = menu(restaurant, "가 일반", false);
        Long mainGa = menu(restaurant, "가 대표", true);
        Long generalGaNew = menu(restaurant, "가 일반", false);
        Long generalNa = menu(restaurant, "나 일반", false);
        Long mainNaNew = menu(restaurant, "나 대표", true);
        em.clear();
        List<Long> expected = List.of(
                mainGa, mainNaNew, mainNa, generalGaNew, generalGaOld, generalNa, generalDa);

        for (int size = 1; size <= expected.size() + 1; size++) {
            assertThat(traverse(restaurant.getId(), null, size)).as("size=%d", size)
                    .containsExactlyElementsOf(expected);
        }
    }

    @Test
    void 제외메뉴와_대표메뉴가_없는_식당도_같은_순서를_유지한다() {
        Restaurant restaurant = restaurant();
        Long ramen = menu(restaurant, "라멘", false);
        Long gyoza = menu(restaurant, "교자", false);
        Long sushi = menu(restaurant, "스시", false);
        Long beer = menu(restaurant, "맥주", false);
        em.clear();

        for (int size = 1; size <= 3; size++) {
            assertThat(traverse(restaurant.getId(), sushi, size))
                    .containsExactly(gyoza, ramen, beer);
        }
    }

    @Test
    void 대소문자나_뒤공백만_다른_메뉴명은_같은_이름으로_보고_ID_내림차순으로_이어간다() {
        Restaurant restaurant = restaurant();
        Long lowerRamen = menu(restaurant, "ramen", false);
        Long upperRamen = menu(restaurant, "Ramen", false);
        Long ga = menu(restaurant, "가", false);
        Long gaSpace = menu(restaurant, "가 ", false);
        Long beer = menu(restaurant, "Beer", false);
        em.clear();

        for (int size = 1; size <= 5; size++) {
            assertThat(traverse(restaurant.getId(), null, size)).as("size=%d", size)
                    .containsExactly(beer, upperRamen, lowerRamen, gaSpace, ga);
        }
    }

    @Test
    void 정렬을_바꿔도_엔화_가격과_원화_환산값을_유지한다() {
        Restaurant restaurant = restaurant();
        menu(restaurant, "나 메뉴", false);
        menu(restaurant, "가 메뉴", false);
        em.clear();

        RestaurantMenuResponse first = service.getRestaurantMenus(restaurant.getId(), null, null, 10)
                .content().getFirst();

        assertThat(first.name()).isEqualTo("가 메뉴");
        assertThat(first.currency()).isEqualTo("JPY");
        assertThat(first.price()).isEqualTo(1_500L);
        assertThat(first.wonEstimate().amount()).isEqualByComparingTo("13685");
        assertThat(first.wonEstimate().krwPer100Jpy()).isEqualByComparingTo("912.34");
    }

    private List<Long> traverse(Long restaurantId, Long excludeMenuId, int size) {
        List<Long> ids = new ArrayList<>();
        Long cursor = null;
        do {
            RestaurantMenuListResponse page = service.getRestaurantMenus(restaurantId, excludeMenuId, cursor, size);
            page.content().forEach(menu -> ids.add(menu.menuId()));
            // 커서가 제자리에 머물면 무한 반복 대신 즉시 실패시킨다
            assertThat(ids).doesNotHaveDuplicates();
            assertThat(page.hasNext()).isEqualTo(page.nextCursor() != null);
            cursor = page.nextCursor();
        } while (cursor != null);
        return ids;
    }

    private Restaurant restaurant() {
        return repository.saveAndFlush(Restaurant.create("메뉴 식당", "メニュー", "summary", "description",
                "address", "area", RestaurantGenre.SUSHI, "food", RestaurantPlaceType.RESTAURANT,
                PriceCurrency.JPY, BigDecimal.ONE, BigDecimal.TEN));
    }

    // 삽입 순서대로 ID가 커지도록 메뉴를 하나씩 저장하고 새 ID를 돌려준다
    private Long menu(Restaurant restaurant, String name, boolean main) {
        Restaurant managed = repository.findById(restaurant.getId()).orElseThrow();
        managed.addMenu(RestaurantMenu.create(name, "설명", null, PriceCurrency.JPY,
                BigDecimal.valueOf(1_500), main));
        repository.saveAndFlush(managed);
        return managed.getMenus().stream().mapToLong(RestaurantMenu::getId).max().orElseThrow();
    }
}
