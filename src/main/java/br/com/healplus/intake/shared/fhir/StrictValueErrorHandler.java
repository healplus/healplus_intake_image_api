package br.com.healplus.intake.shared.fhir;

import ca.uhn.fhir.parser.DataFormatException;
import ca.uhn.fhir.parser.LenientErrorHandler;
import ca.uhn.fhir.parser.json.BaseJsonLikeValue.ScalarType;
import ca.uhn.fhir.parser.json.BaseJsonLikeValue.ValueType;

/**
 * Tratamento de erros do parser HAPI equivalente ao Pydantic da versão Python:
 * valores primitivos inválidos, tipos JSON trocados (por exemplo {@code "64"} em
 * {@code Media.width}) e repetições indevidas são rejeitados; elementos
 * desconhecidos continuam tolerados, como {@code extra="allow"}.
 */
public class StrictValueErrorHandler extends LenientErrorHandler {

    public StrictValueErrorHandler() {
        super(false);
        setErrorOnInvalidValue(true);
    }

    @Override
    public void incorrectJsonType(IParseLocation location, String elementName, ValueType expectedValueType,
            ScalarType expectedScalarType, ValueType foundValueType, ScalarType foundScalarType) {
        throw new DataFormatException(createIncorrectJsonTypeMessage(
                elementName, expectedValueType, expectedScalarType, foundValueType, foundScalarType));
    }

    @Override
    public void unexpectedRepeatingElement(IParseLocation location, String elementName) {
        throw new DataFormatException("Elemento repetido de forma inválida: " + elementName);
    }

    @Override
    public void invalidValue(IParseLocation location, String value, String error) {
        throw new DataFormatException("Valor FHIR inválido: " + error);
    }
}
