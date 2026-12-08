package io.github.olly_org.olly;

import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

class OnRoleCondition extends SpringBootCondition {
  @Override
  public ConditionOutcome getMatchOutcome(
      ConditionContext context, AnnotatedTypeMetadata metadata) {
    Role required =
        (Role) metadata.getAnnotationAttributes(ConditionalOnRole.class.getName()).get("value");
    Set<Role> roles =
        Binder.get(context.getEnvironment())
            .bind("olly.node.roles", Bindable.setOf(Role.class))
            .orElse(EnumSet.allOf(Role.class));

    return roles.contains(required)
        ? ConditionOutcome.match("olly.node.roles contains " + required)
        : ConditionOutcome.noMatch("olly.node.roles does not contain " + required);
  }
}
