package org.stuvvion.stuverp.application.rest

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.auth.User
import org.stuvvion.stuverp.core.port.input.user.ManageUserUseCase
import org.stuvvion.stuverp.core.port.output.email.EmailPort
import java.util.UUID

@RestController
@RequestMapping("/api/v1/auth/users")
class UserController(
    private val manageUserUseCase: ManageUserUseCase,
    private val emailPort: EmailPort
) {

    @GetMapping("/{id}")
    suspend fun getUser(@PathVariable id: UUID): ResponseEntity<User> {
        val user = manageUserUseCase.getUserById(id) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(user)
    }

    @GetMapping("/email/{email}")
    suspend fun getUserByEmail(@PathVariable email: String): ResponseEntity<User> {
        val user = manageUserUseCase.getUserByEmail(email) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(user)
    }

    @PostMapping("/{id}/deactivate")
    suspend fun deactivateUser(@PathVariable id: UUID): ResponseEntity<Void> {
        val user = manageUserUseCase.getUserById(id)
        manageUserUseCase.deactivateUser(id)
        user?.let { emailPort.sendAccountDeactivated(it.email, it.firstName) }
        return ResponseEntity.noContent().build()
    }
}