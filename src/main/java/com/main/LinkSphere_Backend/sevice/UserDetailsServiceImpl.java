package com.main.LinkSphere_Backend.sevice;

import com.main.LinkSphere_Backend.models.User;
import com.main.LinkSphere_Backend.repo.UserRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    @Autowired
    UserRepository userRepository;

    @Override
    @Transactional
    public UserDetails loadUserByUsername(String usernameOrEmail) throws UsernameNotFoundException {
        String trimmed = usernameOrEmail.trim();
        User user = userRepository.findByUsernameOrEmail(trimmed, trimmed.toLowerCase())
                .orElseThrow(() -> new UsernameNotFoundException("User not Found"));
        return UserDetailsImpl.build(user);
    }
}