package com.won.payday.account.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.WonAmount;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 모의 우리은행 자체 계좌 조회. 페이데이의 외부기관 동의/조회 권한과 분리한다. */
@Service
@RequiredArgsConstructor
public class HomeBankAccountService {
    private final BankAccountRepository accounts;

    public record Account(String productName, String maskedNumber, Long balanceKrw, String asOf) {}
    public record HomeAccounts(List<Account> accounts) {}

    @Transactional(readOnly = true)
    public HomeAccounts read(long owner) {
        return new HomeAccounts(accounts.findAllOwnedByUserId(owner).stream()
                .filter(a -> "0010001".equals(a.getInstitutionCode())
                        && "ACTIVE".equals(a.getAccountStatus())
                        && "DEMAND_DEPOSIT".equals(a.getAccountType())
                        && "KRW".equals(a.getCurrencyCode())
                        && Boolean.FALSE.equals(a.getIsMinus()))
                .map(HomeBankAccountService::display)
                .toList());
    }

    private static Account display(BankAccount a) {
        String number = a.getAccountNumberMasked();
        String masked = number != null && number.matches("[*]{1,96}[0-9]{4}")
                ? "****" + number.substring(number.length() - 4) : null;
        String label = a.getProductName();
        Long balance = a.getBalanceAsOf() != null && WonAmount.isValid(a.getBalance()) ? a.getBalance() : null;
        return new Account(label == null || label.isBlank() ? null : label, masked, balance,
                a.getBalanceAsOf() == null ? null : a.getBalanceAsOf().toString());
    }
}
