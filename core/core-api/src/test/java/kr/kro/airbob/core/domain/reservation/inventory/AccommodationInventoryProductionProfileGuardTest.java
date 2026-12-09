package kr.kro.airbob.core.domain.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("context")
class AccommodationInventoryProductionProfileGuardTest {

	@Test
	void rejectsDisabledStartupOrRollingSeed() {
		assertThatThrownBy(() -> guard(false, true).afterPropertiesSet())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("inventory startup and rolling seed");
		assertThatThrownBy(() -> guard(true, false).afterPropertiesSet())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("inventory startup and rolling seed");
	}

	@Test
	void acceptsEnabledLifecycle() {
		assertThatCode(() -> guard(true, true).afterPropertiesSet())
			.doesNotThrowAnyException();
	}

	@Test
	void productionContextFailsBeforeStartupWhenLifecycleIsDisabled() {
		new ApplicationContextRunner()
			.withUserConfiguration(AccommodationInventoryProductionProfileGuard.class)
			.withInitializer(context -> context.getEnvironment().setActiveProfiles("oci"))
			.withPropertyValues(
				"reservation.inventory.startup.enabled=false",
				"reservation.inventory.seed.enabled=true")
			.run(context -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure())
					.hasRootCauseMessage(
						"OCI reservation deployments require inventory startup and rolling seed");
			});
	}

	private AccommodationInventoryProductionProfileGuard guard(boolean startupEnabled, boolean seedEnabled) {
		return new AccommodationInventoryProductionProfileGuard(startupEnabled, seedEnabled);
	}
}
