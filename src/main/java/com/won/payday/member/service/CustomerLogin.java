package com.won.payday.member.service;

import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.LoginInput;

public interface CustomerLogin {
    LoginData login(LoginInput input);
}
