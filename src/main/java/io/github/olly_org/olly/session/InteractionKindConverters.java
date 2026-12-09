package io.github.olly_org.olly.session;

import io.github.olly_org.olly.JdbcConverterProvider;
import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.convert.ReadingConverter;
import org.springframework.data.convert.WritingConverter;
import org.springframework.stereotype.Component;

@Component
class InteractionKindConverters implements JdbcConverterProvider {

  @Override
  public List<?> converters() {
    return List.of(ToString.INSTANCE, FromString.INSTANCE);
  }

  @WritingConverter
  enum ToString implements Converter<InteractionKind, String> {
    INSTANCE;

    @Override
    public String convert(InteractionKind kind) {
      return kind.id();
    }
  }

  @ReadingConverter
  enum FromString implements Converter<String, InteractionKind> {
    INSTANCE;

    @Override
    public InteractionKind convert(String id) {
      return new InteractionKind(id);
    }
  }
}
