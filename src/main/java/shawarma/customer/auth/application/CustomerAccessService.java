package shawarma.customer.auth.application;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shawarma.common.error.ApiException;
import shawarma.common.error.ErrorCode;
import shawarma.customer.auth.persistence.CustomerRepository;

@Service
@RequiredArgsConstructor
public class CustomerAccessService {

    private final CustomerRepository customers;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockCustomer(long userId) {
        if (!customers.lockById(userId)) {
            throw new ApiException(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    "Клиент не найден");
        }
    }
}