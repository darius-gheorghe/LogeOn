package com.sapphyx.logeon.test.data.repository.user

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import app.cash.turbine.test
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Transaction
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.OnboardingResponse
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.BioValidator
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.data.repository.util.user.UsernameValidator
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UserRepositoryTest {

    private lateinit var onboardingPrefs: SharedPreferences
    private lateinit var onboardingEditor: SharedPreferences.Editor
    private val prefsStorage = mutableMapOf<String, Boolean>()
    private lateinit var context: Context
    private lateinit var contentResolver: ContentResolver
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var externalScope: TestScope
    private lateinit var firestore: FirebaseFirestore
    private lateinit var storage: FirebaseStorage
    private lateinit var usernameValidator: UsernameValidator
    private lateinit var bioValidator: BioValidator
    private lateinit var usersCollection: CollectionReference
    private lateinit var usernamesCollection: CollectionReference
    private lateinit var storageRootRef: StorageReference
    private lateinit var repository: UserRepository

    @Before
    fun setUp() {
        prefsStorage.clear()
        context = mockk(relaxed = true)
        contentResolver = mockk(relaxed = true)
        onboardingPrefs = mockk(relaxed = true)
        onboardingEditor = mockk(relaxed = true)
        testDispatcher = StandardTestDispatcher()
        externalScope = TestScope(testDispatcher)
        firestore = mockk(relaxed = true)
        storage = mockk(relaxed = true)
        usernameValidator = mockk()
        bioValidator = mockk {
            every { this@mockk.invoke(any()) } returns BioValidationResult.CORRECT
            every { sanitize(any()) } answers {
                firstArg<String?>()?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
        usersCollection = mockk(relaxed = true)
        usernamesCollection = mockk(relaxed = true)
        storageRootRef = mockk(relaxed = true)

        every { context.contentResolver } returns contentResolver
        every { context.getSharedPreferences(any(), any()) } returns onboardingPrefs
        every { onboardingPrefs.edit() } returns onboardingEditor
        every { onboardingPrefs.getBoolean(any(), any()) } answers {
            prefsStorage[firstArg()] ?: secondArg()
        }
        every { onboardingEditor.putBoolean(any(), any()) } answers {
            prefsStorage[firstArg()] = secondArg()
            onboardingEditor
        }
        every { onboardingEditor.remove(any()) } answers {
            prefsStorage.remove(firstArg())
            onboardingEditor
        }

        every { firestore.collection("users") } returns usersCollection
        every { firestore.collection("usernames") } returns usernamesCollection
        every { storage.reference } returns storageRootRef

        repository = UserRepository(
            context = context,
            externalScope = externalScope,
            firestore = firestore,
            storage = storage,
            usernameValidator = usernameValidator,
            bioValidator = bioValidator
        )
    }

    // -------------------------------------------------------------------------
    // observeUserProfile
    // -------------------------------------------------------------------------

    @Test
    fun `observeUserProfile emits Loading then Success when profile is onboarded`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            val profile = UserProfile(
                uid = "uid-1",
                email = "alex@example.com",
                username = "alex",
                country = "Romania",
                onboardingCompleted = true
            )

            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())

                val snapshot: DocumentSnapshot = mockk {
                    every { toObject(UserProfile::class.java) } returns profile
                }
                listenerSlot.captured.onEvent(snapshot, null)

                assertEquals(UserProfileState.Success(profile), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            externalScope.advanceTimeBy(5_001L.milliseconds)
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `observeUserProfile reuses cached SharedFlow listener across concurrent collectors`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            val profile = UserProfile(
                uid = "uid-1",
                email = "alex@example.com",
                username = "alex",
                country = "Romania",
                onboardingCompleted = true
            )

            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())

                val snapshot: DocumentSnapshot = mockk {
                    every { toObject(UserProfile::class.java) } returns profile
                }
                listenerSlot.captured.onEvent(snapshot, null)
                assertEquals(UserProfileState.Success(profile), awaitItem())

                // Second collector gets replayed Success immediately with zero extra snapshot listeners
                repository.observeUserProfile("uid-1").test {
                    assertEquals(UserProfileState.Success(profile), awaitItem())
                    cancelAndIgnoreRemainingEvents()
                }

                cancelAndIgnoreRemainingEvents()
            }

            verify(exactly = 1) { userDocRef.addSnapshotListener(any()) }
        }

    @Test
    fun `observeUserProfile emits NotFound when profile is null or onboardingCompleted is false`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()

            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())

                val incompleteSnapshot: DocumentSnapshot = mockk {
                    every { toObject(UserProfile::class.java) } returns UserProfile(
                        uid = "uid-1",
                        onboardingCompleted = false
                    )
                }
                listenerSlot.captured.onEvent(incompleteSnapshot, null)
                assertEquals(UserProfileState.NotFound, awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `observeUserProfile emits Error when snapshot listener fails`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            val firestoreException: FirebaseFirestoreException = mockk {
                every { message } returns "Permission denied"
            }

            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())

                listenerSlot.captured.onEvent(null, firestoreException)
                assertEquals(UserProfileState.Error("Permission denied"), awaitItem())

                cancelAndIgnoreRemainingEvents()
            }
        }

    // -------------------------------------------------------------------------
    // checkUsernameAvailable
    // -------------------------------------------------------------------------

    @Test
    fun `checkUsernameAvailable returns format error immediately without querying Firestore`() =
        runTest {
            every { usernameValidator("ab") } returns UsernameValidationResult.TOO_SHORT

            val result = repository.checkUsernameAvailable("ab")

            assertEquals(UsernameValidationResult.TOO_SHORT, result)
            verify(exactly = 0) { usernamesCollection.document(any()) }
        }

    @Test
    fun `checkUsernameAvailable returns ALREADY_TAKEN when username document exists`() = runTest {
        val usernameDocRef: DocumentReference = mockk()
        val snapshot: DocumentSnapshot = mockk { every { exists() } returns true }

        every { usernameValidator("Alex") } returns UsernameValidationResult.CORRECT
        every { usernamesCollection.document("alex") } returns usernameDocRef
        every { usernameDocRef.get() } returns Tasks.forResult(snapshot)
        val result = repository.checkUsernameAvailable("Alex")
        assertEquals(UsernameValidationResult.ALREADY_TAKEN, result)
    }

    @Test
    fun `checkUsernameAvailable returns CORRECT when username document does not exist`() = runTest {
        val usernameDocRef: DocumentReference = mockk()
        val snapshot: DocumentSnapshot = mockk { every { exists() } returns false }
        every { usernameValidator("alex_new") } returns UsernameValidationResult.CORRECT
        every { usernamesCollection.document("alex_new") } returns usernameDocRef
        every { usernameDocRef.get() } returns Tasks.forResult(snapshot)
        val result = repository.checkUsernameAvailable("alex_new")
        assertEquals(UsernameValidationResult.CORRECT, result)
    }

    // -------------------------------------------------------------------------
    // completeOnboarding
    // -------------------------------------------------------------------------

    @Test
    fun `completeOnboarding emits validation errors before touching Firestore`() = runTest {
        every { usernameValidator("") } returns UsernameValidationResult.EMPTY
        repository.completeOnboarding(
            uid = "uid-1",
            email = "alex@example.com",
            username = "",
            displayName = null,
            bio = null,
            dateOfBirthMillis = 961027200000L,
            country = "Romania"
        ).test {
            assertEquals(
                OnboardingResponse.UsernameError(UsernameValidationResult.EMPTY),
                awaitItem()
            )
            awaitComplete()
        }
        every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT
        repository.completeOnboarding(
            uid = "uid-1",
            email = "alex@example.com",
            username = "alex",
            displayName = null,
            bio = null,
            dateOfBirthMillis = null,
            country = "Romania"
        ).test {
            assertEquals(OnboardingResponse.DateOfBirthRequired, awaitItem())
            awaitComplete()
        }
        repository.completeOnboarding(
            uid = "uid-1",
            email = "alex@example.com",
            username = "alex",
            displayName = null,
            bio = null,
            dateOfBirthMillis = 961027200000L,
            country = "   "
        ).test {
            assertEquals(OnboardingResponse.CountryRequired, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `completeOnboarding emits Success when transaction writes username and profile`() =
        runTest {
            val usernameDocRef: DocumentReference = mockk()
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val existingSnapshot: DocumentSnapshot = mockk { every { exists() } returns false }
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usernameValidator("Alex") } returns UsernameValidationResult.CORRECT
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { usersCollection.document("uid-1") } returns userDocRef
            every { transaction.get(usernameDocRef) } returns existingSnapshot
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            repository.completeOnboarding(
                uid = "uid-1",
                email = "alex@example.com",
                username = "Alex",
                displayName = "  Alex Popescu  ",
                bio = "  ",
                dateOfBirthMillis = 961027200000L,
                country = "Romania"
            ).test {
                assertEquals(OnboardingResponse.Loading, awaitItem())
                assertEquals(OnboardingResponse.Success, awaitItem())
                awaitComplete()
            }
            verify(exactly = 1) { transaction.set(usernameDocRef, mapOf("uid" to "uid-1")) }
            verify(exactly = 1) {
                transaction.set(
                    userDocRef,
                    UserProfile(
                        uid = "uid-1",
                        email = "alex@example.com",
                        username = "Alex",
                        displayName = "Alex Popescu",
                        bio = null,
                        dateOfBirthMillis = 961027200000L,
                        country = "Romania",
                        onboardingCompleted = true,
                        photoUrl = null
                    )
                )
            }
        }

    // -------------------------------------------------------------------------
    // uploadProfilePhoto & deleteProfilePhoto
    // -------------------------------------------------------------------------

    @Test
    fun `uploadProfilePhoto compresses image to JPEG and returns download URL`() = runTest {
        val imageUri = Uri.parse("content://media/external/images/media/1")
        val downloadUri = Uri.parse("https://googleapis.com")
        val photoRef: StorageReference = mockk()
        val uploadTask: UploadTask = mockk()
        val taskSnapshot: UploadTask.TaskSnapshot = mockk()
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        val rawBytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bitmap.recycle()
        every { contentResolver.openInputStream(imageUri) } answers {
            ByteArrayInputStream(rawBytes)
        }
        every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
        every { photoRef.putBytes(any(), any()) } returns uploadTask
        every { uploadTask.isComplete } returns true
        every { uploadTask.isSuccessful } returns true
        every { uploadTask.isCanceled } returns false
        every { uploadTask.exception } returns null
        every { uploadTask.result } returns taskSnapshot
        every { photoRef.downloadUrl } returns Tasks.forResult(downloadUri)
        val url = repository.uploadProfilePhoto("uid-1", imageUri)
        assertEquals("https://googleapis.com", url)
        verify(exactly = 1) { photoRef.putBytes(match { it.isNotEmpty() }, any()) }
    }

    @Test
    fun `deleteProfilePhoto ignores OBJECT_NOT_FOUND StorageException`() = runTest {
        val photoRef: StorageReference = mockk()
        val notFoundException: StorageException = mockk {
            every { errorCode } returns StorageException.ERROR_OBJECT_NOT_FOUND
        }
        every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
        every { photoRef.delete() } returns Tasks.forException(notFoundException)
        repository.deleteProfilePhoto("uid-1")
        verify(exactly = 1) { photoRef.delete() }
    }

    @Test
    fun `deleteProfilePhoto rethrows unexpected StorageException`() = runTest {
        val photoRef: StorageReference = mockk()
        val permissionException: StorageException = mockk {
            every { errorCode } returns StorageException.ERROR_NOT_AUTHORIZED
        }
        every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
        every { photoRef.delete() } returns Tasks.forException(permissionException)
        var thrown: Throwable? = null
        try {
            repository.deleteProfilePhoto("uid-1")
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is StorageException)
    }

    // -------------------------------------------------------------------------
    // updateUserProfile
    // -------------------------------------------------------------------------

    @Test
    fun `updateUserProfile updates profile fields including photoUrl and swaps username docs`() =
        runTest {
            val newUsernameDocRef: DocumentReference = mockk()
            val oldUsernameDocRef: DocumentReference = mockk()
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val existingSnapshot: DocumentSnapshot = mockk { every { exists() } returns false }
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usernameValidator("Alex_New") } returns UsernameValidationResult.CORRECT
            every { usernamesCollection.document("alex_new") } returns newUsernameDocRef
            every { usernamesCollection.document("alex") } returns oldUsernameDocRef
            every { usersCollection.document("uid-1") } returns userDocRef
            every { transaction.get(newUsernameDocRef) } returns existingSnapshot
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "Alex_New",
                displayName = "Alex",
                bio = "New bio",
                country = "Romania",
                photoUrl = "https://example.com"
            ).test {
                assertEquals(UpdateProfileResponse.Loading, awaitItem())
                assertEquals(UpdateProfileResponse.Success, awaitItem())
                awaitComplete()
            }
            verify(exactly = 1) { transaction.set(newUsernameDocRef, mapOf("uid" to "uid-1")) }
            verify(exactly = 1) { transaction.delete(oldUsernameDocRef) }
            verify(exactly = 1) {
                transaction.update(
                    userDocRef,
                    mapOf(
                        "username" to "Alex_New",
                        "displayName" to "Alex",
                        "bio" to "New bio",
                        "country" to "Romania",
                        "photoUrl" to "https://example.com"
                    )
                )
            }
        }

    // -------------------------------------------------------------------------
    // deleteUserData
    // -------------------------------------------------------------------------

    @Test
    fun `deleteUserData deletes username doc, taste summary doc, user doc, profile photo, and evicts profile cache`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val tasteProfileCol: CollectionReference = mockk()
            val tasteSummaryDocRef: DocumentReference = mockk()
            val usernameDocRef: DocumentReference = mockk()
            val photoRef: StorageReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            val transaction: Transaction = mockk(relaxed = true)
            val functionSlot = slot<Transaction.Function<Any?>>()

            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.collection("taste_profile") } returns tasteProfileCol
            every { tasteProfileCol.document("summary") } returns tasteSummaryDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
            every { photoRef.delete() } returns Tasks.forResult(null)
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            // Prime profileFlowCache
            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            repository.deleteUserData(uid = "uid-1", username = "Alex")

            verify(exactly = 1) { transaction.delete(usernameDocRef) }
            verify(exactly = 1) { transaction.delete(tasteSummaryDocRef) }
            verify(exactly = 1) { transaction.delete(userDocRef) }
            verify(exactly = 1) { photoRef.delete() }

            // Re-observing after deleteUserData creates a fresh listener rather than serving evicted entry
            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            verify(exactly = 2) { userDocRef.addSnapshotListener(any()) }
        }

    // -------------------------------------------------------------------------
    // Additional edge-case & branch coverage tests
    // -------------------------------------------------------------------------

    @Test
    fun `checkUsernameAvailable falls back to CORRECT when Firestore throws`() = runTest {
        val usernameDocRef: DocumentReference = mockk()
        every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT
        every { usernamesCollection.document("alex") } returns usernameDocRef
        every { usernameDocRef.get() } returns Tasks.forException(RuntimeException("Network error"))
        val result = repository.checkUsernameAvailable("alex")
        assertEquals(UsernameValidationResult.CORRECT, result)
    }

    @Test
    fun `completeOnboarding emits UsernameError ALREADY_TAKEN and generic Error on failure`() =
        runTest {
            val usernameDocRef: DocumentReference = mockk()
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val takenSnapshot: DocumentSnapshot = mockk { every { exists() } returns true }
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usernameValidator("Alex") } returns UsernameValidationResult.CORRECT
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { usersCollection.document("uid-1") } returns userDocRef
            every { transaction.get(usernameDocRef) } returns takenSnapshot
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            repository.completeOnboarding(
                uid = "uid-1",
                email = "alex@example.com",
                username = "Alex",
                displayName = null,
                bio = null,
                dateOfBirthMillis = 961027200000L,
                country = "Romania"
            ).test {
                assertEquals(OnboardingResponse.Loading, awaitItem())
                assertEquals(
                    OnboardingResponse.UsernameError(UsernameValidationResult.ALREADY_TAKEN),
                    awaitItem()
                )
                awaitComplete()
            }
            every { firestore.runTransaction<Any?>(any()) } returns Tasks.forException(
                RuntimeException("Write failed")
            )
            repository.completeOnboarding(
                uid = "uid-1",
                email = "alex@example.com",
                username = "Alex",
                displayName = null,
                bio = null,
                dateOfBirthMillis = 961027200000L,
                country = "Romania"
            ).test {
                assertEquals(OnboardingResponse.Loading, awaitItem())
                assertEquals(OnboardingResponse.Error("Write failed"), awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun `uploadProfilePhoto handles small image without downscaling and throws on unreadable stream`() =
        runTest {
            val smallUri = Uri.parse("content://media/external/images/media/2")
            val invalidUri = Uri.parse("content://media/external/images/media/3")
            val downloadUri = Uri.parse("https://googleapis.com")
            val photoRef: StorageReference = mockk()
            val uploadTask: UploadTask = mockk()
            val taskSnapshot: UploadTask.TaskSnapshot = mockk()
            val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            val rawBytes = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            bitmap.recycle()
            every { contentResolver.openInputStream(smallUri) } answers {
                ByteArrayInputStream(rawBytes)
            }
            every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
            every { photoRef.putBytes(any(), any()) } returns uploadTask
            every { uploadTask.isComplete } returns true
            every { uploadTask.isSuccessful } returns true
            every { uploadTask.isCanceled } returns false
            every { uploadTask.exception } returns null
            every { uploadTask.result } returns taskSnapshot
            every { photoRef.downloadUrl } returns Tasks.forResult(downloadUri)
            val url = repository.uploadProfilePhoto("uid-1", smallUri)
            assertEquals("https://googleapis.com", url)
            every { contentResolver.openInputStream(invalidUri) } returns null
            var thrown: Throwable? = null
            try {
                repository.uploadProfilePhoto("uid-1", invalidUri)
            } catch (e: Throwable) {
                thrown = e
            }
            assertTrue(thrown is IllegalArgumentException)
        }

    @Test
    fun `deleteProfilePhoto rethrows generic Exception`() = runTest {
        val photoRef: StorageReference = mockk()
        every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
        every { photoRef.delete() } returns Tasks.forException(RuntimeException("Storage unavailable"))
        var thrown: Throwable? = null
        try {
            repository.deleteProfilePhoto("uid-1")
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue(thrown is RuntimeException)
    }

    @Test
    fun `updateUserProfile covers validation errors, unchanged username, conflict, and generic Error`() =
        runTest {
            every { usernameValidator("x") } returns UsernameValidationResult.TOO_SHORT
            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "x",
                displayName = null,
                bio = null,
                country = "Romania",
                photoUrl = null
            ).test {
                assertEquals(
                    UpdateProfileResponse.UsernameError(UsernameValidationResult.TOO_SHORT),
                    awaitItem()
                )
                awaitComplete()
            }
            every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT
            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = null,
                bio = null,
                country = "",
                photoUrl = null
            ).test {
                assertEquals(UpdateProfileResponse.CountryRequired, awaitItem())
                awaitComplete()
            }
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usersCollection.document("uid-1") } returns userDocRef
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = null,
                country = "Romania",
                photoUrl = null
            ).test {
                assertEquals(UpdateProfileResponse.Loading, awaitItem())
                assertEquals(UpdateProfileResponse.Success, awaitItem())
                awaitComplete()
            }
            every { firestore.runTransaction<Any?>(any()) } returns Tasks.forException(
                RuntimeException("Update timeout")
            )
            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "Alex",
                bio = null,
                country = "Romania",
                photoUrl = null
            ).test {
                assertEquals(UpdateProfileResponse.Loading, awaitItem())
                assertEquals(UpdateProfileResponse.Error("Update timeout"), awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun `deleteUserData skips username deletion when username is blank and rethrows on failure`() =
        runTest {
            val userDocRef: DocumentReference = mockk()
            val tasteProfileCol: CollectionReference = mockk()
            val tasteSummaryDocRef: DocumentReference = mockk()
            val usernameDocRef: DocumentReference = mockk()
            val photoRef: StorageReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.collection("taste_profile") } returns tasteProfileCol
            every { tasteProfileCol.document("summary") } returns tasteSummaryDocRef
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
            every { photoRef.delete() } returns Tasks.forResult(null)
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            repository.deleteUserData(uid = "uid-1", username = "   ")
            verify(exactly = 0) { usernamesCollection.document(any()) }
            verify(exactly = 1) { transaction.delete(tasteSummaryDocRef) }
            verify(exactly = 1) { transaction.delete(userDocRef) }
            verify(exactly = 1) { photoRef.delete() }
            every { firestore.runTransaction<Any?>(any()) } returns Tasks.forException(
                RuntimeException("Delete failed")
            )
            var thrown: Throwable? = null
            try {
                repository.deleteUserData(uid = "uid-1", username = "alex")
            } catch (e: Throwable) {
                thrown = e
            }
            assertTrue(thrown is RuntimeException)
        }

    // -------------------------------------------------------------------------
    // searchUsers
    // -------------------------------------------------------------------------

    @Test
    fun `searchUsers returns empty list when trimmed query has fewer than 2 characters`() =
        runTest {
            val resultEmpty = repository.searchUsers("   ")
            val resultSingle = repository.searchUsers(" a ")

            assertTrue(resultEmpty.isEmpty())
            assertTrue(resultSingle.isEmpty())
            verify(exactly = 0) { usersCollection.orderBy(any<String>()) }
        }

    @Test
    fun `searchUsers queries Firestore, filters onboarded and excludeUid, and caches results`() =
        runTest {
            val query: Query = mockk(relaxed = true)
            val alex = UserProfile(uid = "uid-1", username = "alex", onboardingCompleted = true)
            val alexa = UserProfile(uid = "uid-2", username = "alexa", onboardingCompleted = true)
            val incomplete =
                UserProfile(uid = "uid-3", username = "alex_draft", onboardingCompleted = false)

            val doc1: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alex }
            val doc2: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alexa }
            val doc3: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns incomplete }
            val snapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1, doc2, doc3)
            }

            every { usersCollection.orderBy("username") } returns query
            every { query.startAt("al") } returns query
            every { query.endAt("al\uf8ff") } returns query
            every { query.limit(20L) } returns query
            every { query.get() } returns Tasks.forResult(snapshot)

            // First call queries Firestore and excludes uid-1
            val firstResult = repository.searchUsers("  AL  ", excludeUid = "uid-1")
            assertEquals(listOf(alexa), firstResult)

            // Second call with different excludeUid hits searchCache without calling Firestore again
            val secondResult = repository.searchUsers("al", excludeUid = "uid-2")
            assertEquals(listOf(alex), secondResult)

            verify(exactly = 1) { query.get() }
        }

    @Test(expected = RuntimeException::class)
    fun `searchUsers rethrows exception when Firestore query fails`() = runTest {
        val query: Query = mockk(relaxed = true)
        every { usersCollection.orderBy("username") } returns query
        every { query.startAt("al") } returns query
        every { query.endAt("al\uf8ff") } returns query
        every { query.limit(20L) } returns query
        every { query.get() } returns Tasks.forException(RuntimeException("Network failure"))

        repository.searchUsers("al")
    }

    @Test
    fun `deleteUserData clears searchCache so deleted users are not returned from cache`() =
        runTest {
            val query: Query = mockk(relaxed = true)
            val alex = UserProfile(uid = "uid-1", username = "alex", onboardingCompleted = true)
            val doc1: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alex }
            val snapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1)
            }

            every { usersCollection.orderBy("username") } returns query
            every { query.startAt("al") } returns query
            every { query.endAt("al\uf8ff") } returns query
            every { query.limit(20L) } returns query
            every { query.get() } returns Tasks.forResult(snapshot)

            // Populate searchCache
            assertEquals(listOf(alex), repository.searchUsers("al"))

            // Delete user data
            val userDocRef: DocumentReference = mockk()
            val tasteProfileCol: CollectionReference = mockk()
            val tasteSummaryDocRef: DocumentReference = mockk()
            val usernameDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.collection("taste_profile") } returns tasteProfileCol
            every { tasteProfileCol.document("summary") } returns tasteSummaryDocRef
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            val photoRef: StorageReference = mockk()
            every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
            every { photoRef.delete() } returns Tasks.forResult(null)

            repository.deleteUserData(uid = "uid-1", username = "alex")

            // Next searchUsers("al") must hit Firestore again instead of stale cache
            repository.searchUsers("al")
            verify(exactly = 2) { query.get() }
        }

    // -------------------------------------------------------------------------
    // Snapshot & session cache helpers
    // -------------------------------------------------------------------------

    @Test
    fun `searchUsers seeds profileSnapshotCache for instant getCachedUserProfile and observeUserProfile`() =
        runTest(testDispatcher) {
            val query: Query = mockk(relaxed = true)
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val alex = UserProfile(uid = "uid-1", username = "alex", onboardingCompleted = true)
            val doc1: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alex }
            val snapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1)
            }

            every { usersCollection.orderBy("username") } returns query
            every { query.startAt("al") } returns query
            every { query.endAt("al\uf8ff") } returns query
            every { query.limit(20L) } returns query
            every { query.get() } returns Tasks.forResult(snapshot)
            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(any()) } returns registration

            assertEquals(null, repository.getCachedUserProfile("uid-1"))

            repository.searchUsers("al")

            // Synchronously available after search
            assertEquals(alex, repository.getCachedUserProfile("uid-1"))

            // observeUserProfile emits cached Success immediately instead of Loading
            repository.observeUserProfile("uid-1").test {
                assertEquals(UserProfileState.Success(alex), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `updateUserProfile invalidates searchCache and updates profileSnapshotCache`() =
        runTest {
            val query: Query = mockk(relaxed = true)
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val functionSlot = slot<Transaction.Function<Any?>>()
            val alex = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Old Name",
                country = "Romania",
                onboardingCompleted = true
            )
            val doc1: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alex }
            val snapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1)
            }

            every { usersCollection.orderBy("username") } returns query
            every { query.startAt("al") } returns query
            every { query.endAt("al\uf8ff") } returns query
            every { query.limit(20L) } returns query
            every { query.get() } returns Tasks.forResult(snapshot)
            every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT
            every { usersCollection.document("uid-1") } returns userDocRef
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            // Prime searchCache & profileSnapshotCache
            repository.searchUsers("al")

            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = "New Name",
                bio = null,
                country = "Romania",
                photoUrl = null
            ).test {
                assertEquals(UpdateProfileResponse.Loading, awaitItem())
                assertEquals(UpdateProfileResponse.Success, awaitItem())
                awaitComplete()
            }

            assertEquals("New Name", repository.getCachedUserProfile("uid-1")?.displayName)

            // Next search re-queries Firestore because searchCache was invalidated
            repository.searchUsers("al")
            verify(exactly = 2) { query.get() }
        }

    @Test
    fun `clearUserCaches clears profileSnapshotCache and searchCache`() =
        runTest {
            val query: Query = mockk(relaxed = true)
            val alex = UserProfile(uid = "uid-1", username = "alex", onboardingCompleted = true)
            val doc1: DocumentSnapshot =
                mockk { every { toObject(UserProfile::class.java) } returns alex }
            val snapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1)
            }

            every { usersCollection.orderBy("username") } returns query
            every { query.startAt("al") } returns query
            every { query.endAt("al\uf8ff") } returns query
            every { query.limit(20L) } returns query
            every { query.get() } returns Tasks.forResult(snapshot)

            repository.searchUsers("al")
            assertEquals(alex, repository.getCachedUserProfile("uid-1"))

            repository.clearUserCaches()

            assertEquals(null, repository.getCachedUserProfile("uid-1"))
            repository.searchUsers("al")
            verify(exactly = 2) { query.get() }
        }

    @Test
    fun `searchUsers caches results within TTL and refreshes after 60 seconds`() = runTest {
        val query: Query = mockk()
        val profile = UserProfile(
            uid = "uid-2",
            username = "alexia",
            onboardingCompleted = true
        )
        val docSnapshot: DocumentSnapshot = mockk {
            every { toObject(UserProfile::class.java) } returns profile
        }
        val querySnapshot: QuerySnapshot = mockk {
            every { documents } returns listOf(docSnapshot)
        }

        every { usersCollection.orderBy("username") } returns query
        every { query.startAt("al") } returns query
        every { query.endAt("al\uf8ff") } returns query
        every { query.limit(20L) } returns query
        every { query.get() } returns Tasks.forResult(querySnapshot)

        var now = 1_000_000L
        repository.currentTimeMillisProvider = { now }

        // 1. Cold query hits Firestore
        val first = repository.searchUsers("al", excludeUid = "uid-1")
        assertEquals(listOf(profile), first)
        verify(exactly = 1) { query.get() }

        // 2. Within 60s TTL serves from cache without hitting Firestore
        now += 30_000L
        val cached = repository.searchUsers("al", excludeUid = "uid-1")
        assertEquals(listOf(profile), cached)
        verify(exactly = 1) { query.get() }

        // 3. Past 60s TTL expires cache and queries Firestore again
        now += 31_000L
        val refreshed = repository.searchUsers("al", excludeUid = "uid-1")
        assertEquals(listOf(profile), refreshed)
        verify(exactly = 2) { query.get() }
    }

    @Test
    fun `observeUserProfile evicts eldest SharedFlow entry when exceeding 50 cached users`() =
        runTest(testDispatcher) {
            val registration: ListenerRegistration = mockk(relaxed = true)
            val docRefs = (0..50).associate { i ->
                val uid = "uid-$i"
                val docRef: DocumentReference = mockk {
                    every { addSnapshotListener(any()) } returns registration
                }
                every { usersCollection.document(uid) } returns docRef
                uid to docRef
            }

            // Observe 51 distinct users so uid-0 is evicted from the 50-entry LRU cache
            for (i in 0..50) {
                repository.observeUserProfile("uid-$i").test {
                    assertEquals(UserProfileState.Loading, awaitItem())
                    cancelAndIgnoreRemainingEvents()
                }
            }

            // Re-observing uid-0 creates a second snapshot listener because it was evicted
            repository.observeUserProfile("uid-0").test {
                assertEquals(UserProfileState.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            verify(exactly = 2) { docRefs.getValue("uid-0").addSnapshotListener(any()) }
        }

    @Test
    fun `isOnboardingCompletedLocally returns false by default and true after completeOnboarding`() =
        runTest {
            assertFalse(repository.isOnboardingCompletedLocally("uid-1"))

            val usernameDocRef: DocumentReference = mockk()
            val userDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val availableSnapshot: DocumentSnapshot = mockk { every { exists() } returns false }
            val functionSlot = slot<Transaction.Function<Any?>>()

            every { usernameValidator("Alex") } returns UsernameValidationResult.CORRECT
            every { usernamesCollection.document("alex") } returns usernameDocRef
            every { usersCollection.document("uid-1") } returns userDocRef
            every { transaction.get(usernameDocRef) } returns availableSnapshot
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            repository.completeOnboarding(
                uid = "uid-1",
                email = "alex@example.com",
                username = "Alex",
                displayName = null,
                bio = null,
                dateOfBirthMillis = 961027200000L,
                country = "Romania"
            ).test {
                assertEquals(OnboardingResponse.Loading, awaitItem())
                assertEquals(OnboardingResponse.Success, awaitItem())
                awaitComplete()
            }

            assertTrue(repository.isOnboardingCompletedLocally("uid-1"))
        }

    @Test
    fun `deleteUserData clears local onboarding flag`() = runTest {
        prefsStorage["onboarded_uid-1"] = true
        assertTrue(repository.isOnboardingCompletedLocally("uid-1"))

        val userDocRef: DocumentReference = mockk()
        val tasteProfileCol: CollectionReference = mockk()
        val tasteSummaryDocRef: DocumentReference = mockk()
        val usernameDocRef: DocumentReference = mockk()
        val transaction: Transaction = mockk(relaxed = true)
        val functionSlot = slot<Transaction.Function<Any?>>()
        every { usersCollection.document("uid-1") } returns userDocRef
        every { userDocRef.collection("taste_profile") } returns tasteProfileCol
        every { tasteProfileCol.document("summary") } returns tasteSummaryDocRef
        every { usernamesCollection.document("alex") } returns usernameDocRef
        every { firestore.runTransaction(capture(functionSlot)) } answers {
            functionSlot.captured.apply(transaction)
            Tasks.forResult(null)
        }
        val photoRef: StorageReference = mockk()
        every { storageRootRef.child("profile_photos/uid-1/avatar.jpg") } returns photoRef
        every { photoRef.delete() } returns Tasks.forResult(null)

        repository.deleteUserData(uid = "uid-1", username = "alex")

        assertFalse(repository.isOnboardingCompletedLocally("uid-1"))
        verify { onboardingEditor.remove("onboarded_uid-1") }
        verify { onboardingEditor.apply() }
    }

    @Test
    fun `observeUserProfile shares a single Firestore listener across concurrent collectors`() =
        runTest(testDispatcher) {
            val userDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            val flow1 = repository.observeUserProfile("uid-1")
            val flow2 = repository.observeUserProfile("uid-1")

            assertSame(flow1, flow2)

            flow1.test {
                assertEquals(UserProfileState.Loading, awaitItem())
                flow2.test {
                    assertEquals(UserProfileState.Loading, awaitItem())
                    cancelAndIgnoreRemainingEvents()
                }
                cancelAndIgnoreRemainingEvents()
            }

            verify(exactly = 1) { userDocRef.addSnapshotListener(any()) }
        }

    // -------------------------------------------------------------------------
    // observeIsFollowing, toggleFollow, getFollowingUserIds & followingUidsFlow
    // -------------------------------------------------------------------------

    @Test
    fun `observeIsFollowing emits false immediately for blank or self uid without querying Firestore`() =
        runTest(testDispatcher) {
            repository.observeIsFollowing("", "uid-2").test {
                assertFalse(awaitItem())
                awaitComplete()
            }
            repository.observeIsFollowing("uid-1", "uid-1").test {
                assertFalse(awaitItem())
                awaitComplete()
            }
            verify(exactly = 0) { usersCollection.document(any()) }
        }

    @Test
    fun `observeIsFollowing emits snapshot state, updates followingUidsFlow, and reuses SharedFlow cache`() =
        runTest(testDispatcher) {
            val targetDocRef: DocumentReference = mockk()
            val followersCollection: CollectionReference = mockk()
            val followerDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()

            every { usersCollection.document("uid-target") } returns targetDocRef
            every { targetDocRef.collection("followers") } returns followersCollection
            every { followersCollection.document("uid-current") } returns followerDocRef
            every { followerDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeIsFollowing("uid-current", "uid-target").test {
                externalScope.testScheduler.runCurrent()

                val snapshot: DocumentSnapshot = mockk {
                    every { exists() } returns true
                }
                listenerSlot.captured.onEvent(snapshot, null)

                assertTrue(awaitItem())
                assertEquals(setOf("uid-target"), repository.followingUidsFlow.value)

                // Second collector receives cached replay immediately with zero extra snapshot listeners
                repository.observeIsFollowing("uid-current", "uid-target").test {
                    assertTrue(awaitItem())
                    cancelAndIgnoreRemainingEvents()
                }

                cancelAndIgnoreRemainingEvents()
            }

            verify(exactly = 1) { followerDocRef.addSnapshotListener(any()) }
        }

    @Test
    fun `observeIsFollowing falls back to cached value when snapshot listener fails`() =
        runTest(testDispatcher) {
            val targetDocRef: DocumentReference = mockk()
            val followersCollection: CollectionReference = mockk()
            val followerDocRef: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            val firestoreException: FirebaseFirestoreException = mockk(relaxed = true)

            every { usersCollection.document("uid-target") } returns targetDocRef
            every { targetDocRef.collection("followers") } returns followersCollection
            every { followersCollection.document("uid-current") } returns followerDocRef
            every { followerDocRef.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeIsFollowing("uid-current", "uid-target").test {
                externalScope.testScheduler.runCurrent()

                val snapshot: DocumentSnapshot = mockk { every { exists() } returns true }
                listenerSlot.captured.onEvent(snapshot, null)
                assertTrue(awaitItem())

                // Simulate error after cache is populated -> replays cached true
                listenerSlot.captured.onEvent(null, firestoreException)
                expectNoEvents()

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `toggleFollow creates follow edges, updates caches and followingUidsFlow, and adjusts profile counts`() =
        runTest(testDispatcher) {
            val currentDocRef: DocumentReference = mockk()
            val targetDocRef: DocumentReference = mockk()
            val followersCollection: CollectionReference = mockk()
            val followingCollection: CollectionReference = mockk()
            val followerDocRef: DocumentReference = mockk()
            val followingDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val existingFollowerSnap: DocumentSnapshot = mockk { every { exists() } returns false }
            val functionSlot = slot<Transaction.Function<Any?>>()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val profileSlot = slot<EventListener<DocumentSnapshot>>()

            // Seed target profile in profileSnapshotCache via observeUserProfile
            every { usersCollection.document("uid-target") } returns targetDocRef
            every { targetDocRef.addSnapshotListener(capture(profileSlot)) } returns registration
            repository.observeUserProfile("uid-target").test {
                externalScope.testScheduler.runCurrent()
                assertEquals(UserProfileState.Loading, awaitItem())
                val snap: DocumentSnapshot = mockk {
                    every { toObject(UserProfile::class.java) } returns UserProfile(
                        uid = "uid-target",
                        username = "creator",
                        country = "Romania",
                        onboardingCompleted = true,
                        followerCount = 10L
                    )
                }
                profileSlot.captured.onEvent(snap, null)
                assertTrue(awaitItem() is UserProfileState.Success)
                cancelAndIgnoreRemainingEvents()
            }
            externalScope.advanceTimeBy(5_001L.milliseconds)

            every { usersCollection.document("uid-current") } returns currentDocRef
            every { targetDocRef.collection("followers") } returns followersCollection
            every { followersCollection.document("uid-current") } returns followerDocRef
            every { currentDocRef.collection("following") } returns followingCollection
            every { followingCollection.document("uid-target") } returns followingDocRef
            every { transaction.get(followerDocRef) } returns existingFollowerSnap
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            val nowFollowing = repository.toggleFollow(
                currentUid = "uid-current",
                targetUid = "uid-target",
                currentlyFollowing = false
            )

            assertTrue(nowFollowing)
            assertEquals(setOf("uid-target"), repository.followingUidsFlow.value)
            assertEquals(
                11L,
                repository.getCachedUserProfile("uid-target")?.followerCount
            )
            verify(exactly = 1) { transaction.set(followerDocRef, any()) }
            verify(exactly = 1) { transaction.set(followingDocRef, any()) }
        }

    @Test
    fun `toggleFollow removes follow edges when unfollowing and decrements followerCount`() =
        runTest(testDispatcher) {
            val currentDocRef: DocumentReference = mockk()
            val targetDocRef: DocumentReference = mockk()
            val followersCollection: CollectionReference = mockk()
            val followingCollection: CollectionReference = mockk()
            val followerDocRef: DocumentReference = mockk()
            val followingDocRef: DocumentReference = mockk()
            val transaction: Transaction = mockk(relaxed = true)
            val existingFollowerSnap: DocumentSnapshot = mockk { every { exists() } returns true }
            val functionSlot = slot<Transaction.Function<Any?>>()

            every { usersCollection.document("uid-current") } returns currentDocRef
            every { usersCollection.document("uid-target") } returns targetDocRef
            every { targetDocRef.collection("followers") } returns followersCollection
            every { followersCollection.document("uid-current") } returns followerDocRef
            every { currentDocRef.collection("following") } returns followingCollection
            every { followingCollection.document("uid-target") } returns followingDocRef
            every { transaction.get(followerDocRef) } returns existingFollowerSnap
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            val nowFollowing = repository.toggleFollow(
                currentUid = "uid-current",
                targetUid = "uid-target",
                currentlyFollowing = true
            )

            assertFalse(nowFollowing)
            assertTrue(repository.followingUidsFlow.value.isEmpty())
            verify(exactly = 1) { transaction.delete(followerDocRef) }
            verify(exactly = 1) { transaction.delete(followingDocRef) }
        }

    @Test
    fun `getFollowingUserIds hydrates once per session and serves subsequent calls from memory`() =
        runTest {
            val currentDocRef: DocumentReference = mockk()
            val followingCollection: CollectionReference = mockk()
            val doc1: DocumentSnapshot = mockk { every { id } returns "uid-a" }
            val doc2: DocumentSnapshot = mockk { every { id } returns "uid-b" }
            val querySnapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1, doc2)
            }

            every { usersCollection.document("uid-current") } returns currentDocRef
            every { currentDocRef.collection("following") } returns followingCollection
            every { followingCollection.get() } returns Tasks.forResult(querySnapshot)
            val firstCall = repository.getFollowingUserIds(
                currentUid = "uid-current",
                targetUids = listOf("uid-a", "uid-c", "uid-current")
            )
            assertEquals(setOf("uid-a"), firstCall)
            assertEquals(setOf("uid-a", "uid-b"), repository.followingUidsFlow.value)
            // Second call for different target UIDs hits session cache -> zero extra Firestore reads
            val secondCall = repository.getFollowingUserIds(
                currentUid = "uid-current",
                targetUids = listOf("uid-b", "uid-d")
            )
            assertEquals(setOf("uid-b"), secondCall)
            verify(exactly = 1) { followingCollection.get() }
        }

    @Test
    fun `clearUserCaches resets followingCache, followingHydratedUids, and followingUidsFlow`() =
        runTest {
            val currentDocRef: DocumentReference = mockk()
            val followingCollection: CollectionReference = mockk()
            val doc1: DocumentSnapshot = mockk { every { id } returns "uid-a" }
            val querySnapshot: QuerySnapshot = mockk {
                every { documents } returns listOf(doc1)
            }
            every { usersCollection.document("uid-current") } returns currentDocRef
            every { currentDocRef.collection("following") } returns followingCollection
            every { followingCollection.get() } returns Tasks.forResult(querySnapshot)
            repository.getFollowingUserIds("uid-current", listOf("uid-a"))
            assertEquals(setOf("uid-a"), repository.followingUidsFlow.value)
            repository.clearUserCaches()
            assertTrue(repository.followingUidsFlow.value.isEmpty())
            assertNull(repository.getCachedUserProfile("uid-current"))
            // Subsequent call re-hydrates from Firestore after cache clear
            repository.getFollowingUserIds("uid-current", listOf("uid-a"))
            verify(exactly = 2) { followingCollection.get() }
        }

    // -------------------------------------------------------------------------
    // ensureFollowerIdsLoaded, getFollowingUsers, getFollowerUsers, removeFollower
    // -------------------------------------------------------------------------

    @Test
    fun `ensureFollowerIdsLoaded hydrates followerUidsFlow once per session and resets on clearUserCaches`() =
        runTest {
            val currentUserDoc: DocumentReference = mockk()
            val followersCol: CollectionReference = mockk()
            val docA: DocumentSnapshot = mockk { every { id } returns "follower-1" }
            val docB: DocumentSnapshot = mockk { every { id } returns "follower-2" }
            val snap: QuerySnapshot = mockk { every { documents } returns listOf(docA, docB) }

            every { usersCollection.document("uid-1") } returns currentUserDoc
            every { currentUserDoc.collection("followers") } returns followersCol
            every { followersCol.get() } returns Tasks.forResult(snap)

            val firstResult = repository.ensureFollowerIdsLoaded("uid-1")
            assertEquals(setOf("follower-1", "follower-2"), firstResult)
            assertEquals(setOf("follower-1", "follower-2"), repository.followerUidsFlow.value)

            // Second call uses session hydration guard -> zero extra Firestore reads
            val secondResult = repository.ensureFollowerIdsLoaded("uid-1")
            assertEquals(setOf("follower-1", "follower-2"), secondResult)
            verify(exactly = 1) { followersCol.get() }

            // Clearing caches resets flow and allows re-hydration
            repository.clearUserCaches()
            assertEquals(emptySet<String>(), repository.followerUidsFlow.value)
            repository.ensureFollowerIdsLoaded("uid-1")
            verify(exactly = 2) { followersCol.get() }
        }

    @Test
    fun `getFollowingUsers batches profile lookups, preserves order, and caches results`() =
        runTest {
            val userDoc: DocumentReference = mockk()
            val followingCol: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val edge1: DocumentSnapshot = mockk { every { id } returns "u-2" }
            val edge2: DocumentSnapshot = mockk { every { id } returns "u-1" }
            val edgeSnap: QuerySnapshot = mockk { every { documents } returns listOf(edge1, edge2) }

            val profile1 = UserProfile(uid = "u-1", username = "one", onboardingCompleted = true)
            val profile2 = UserProfile(uid = "u-2", username = "two", onboardingCompleted = true)

            val batchQuery: Query = mockk()
            val profileDoc1: DocumentSnapshot = mockk {
                every { id } returns "u-1"
                every { toObject(UserProfile::class.java) } returns profile1
            }
            val profileDoc2: DocumentSnapshot = mockk {
                every { id } returns "u-2"
                every { toObject(UserProfile::class.java) } returns profile2
            }
            val batchSnap: QuerySnapshot = mockk {
                every { documents } returns listOf(profileDoc1, profileDoc2)
            }

            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("following") } returns followingCol
            every {
                followingCol.orderBy("createdAt", Query.Direction.DESCENDING)
            } returns orderedQuery
            every { orderedQuery.get() } returns Tasks.forResult(edgeSnap)
            every {
                usersCollection.whereIn(
                    com.google.firebase.firestore.FieldPath.documentId(),
                    listOf("u-2", "u-1")
                )
            } returns batchQuery
            every { batchQuery.get() } returns Tasks.forResult(batchSnap)

            // First call fetches edge IDs + 1 batched whereIn query and preserves edge order [u-2, u-1]
            val result = repository.getFollowingUsers("uid-1")
            assertEquals(listOf(profile2, profile1), result)

            // Second call without forceRefresh hits memory cache -> zero extra queries
            val cachedResult = repository.getFollowingUsers("uid-1", forceRefresh = false)
            assertEquals(listOf(profile2, profile1), cachedResult)
            verify(exactly = 1) { orderedQuery.get() }
            verify(exactly = 1) { batchQuery.get() }

            // forceRefresh = true re-queries edge list, while profiles still resolve from profileSnapshotCache
            repository.getFollowingUsers("uid-1", forceRefresh = true)
            verify(exactly = 2) { orderedQuery.get() }
            verify(exactly = 1) { batchQuery.get() }

            // Clearing user caches forces both edge list and batched profile lookup to re-query Firestore
            repository.clearUserCaches()
            repository.getFollowingUsers("uid-1")
            verify(exactly = 3) { orderedQuery.get() }
            verify(exactly = 2) { batchQuery.get() }
        }

    @Test
    fun `getFollowerUsers fetches follower profiles in descending order`() = runTest {
        val userDoc: DocumentReference = mockk()
        val followersCol: CollectionReference = mockk()
        val orderedQuery: Query = mockk()
        val edge1: DocumentSnapshot = mockk { every { id } returns "f-1" }
        val edgeSnap: QuerySnapshot = mockk { every { documents } returns listOf(edge1) }

        val followerProfile =
            UserProfile(uid = "f-1", username = "follower1", onboardingCompleted = true)
        val batchQuery: Query = mockk()
        val profileDoc: DocumentSnapshot = mockk {
            every { id } returns "f-1"
            every { toObject(UserProfile::class.java) } returns followerProfile
        }
        val batchSnap: QuerySnapshot = mockk { every { documents } returns listOf(profileDoc) }

        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("followers") } returns followersCol
        every {
            followersCol.orderBy("createdAt", Query.Direction.DESCENDING)
        } returns orderedQuery
        every { orderedQuery.get() } returns Tasks.forResult(edgeSnap)
        every {
            usersCollection.whereIn(
                com.google.firebase.firestore.FieldPath.documentId(),
                listOf("f-1")
            )
        } returns batchQuery
        every { batchQuery.get() } returns Tasks.forResult(batchSnap)

        val result = repository.getFollowerUsers("uid-1")
        assertEquals(listOf(followerProfile), result)
    }

    @Test
    fun `removeFollower deletes reciprocal edge docs, decrements counts, and updates followerUidsFlow`() =
        runTest {
            val currentUserRef: DocumentReference = mockk()
            val followerUserRef: DocumentReference = mockk()
            val currentFollowersCol: CollectionReference = mockk()
            val followerFollowingCol: CollectionReference = mockk()
            val followerDocRef: DocumentReference = mockk()
            val followingDocRef: DocumentReference = mockk()

            // Seed followerUidsFlow with "f-1"
            val initialSnap: QuerySnapshot = mockk {
                every { documents } returns listOf(mockk { every { id } returns "f-1" })
            }
            every { usersCollection.document("uid-1") } returns currentUserRef
            every { usersCollection.document("f-1") } returns followerUserRef
            every { currentUserRef.collection("followers") } returns currentFollowersCol
            every { followerUserRef.collection("following") } returns followerFollowingCol
            every { currentFollowersCol.get() } returns Tasks.forResult(initialSnap)
            every { currentFollowersCol.document("f-1") } returns followerDocRef
            every { followerFollowingCol.document("uid-1") } returns followingDocRef

            repository.ensureFollowerIdsLoaded("uid-1")
            assertEquals(setOf("f-1"), repository.followerUidsFlow.value)

            val transaction: Transaction = mockk(relaxed = true)
            val existingEdgeSnap: DocumentSnapshot = mockk { every { exists() } returns true }
            val functionSlot = slot<Transaction.Function<Any?>>()
            every { transaction.get(followerDocRef) } returns existingEdgeSnap
            every { firestore.runTransaction(capture(functionSlot)) } answers {
                functionSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            repository.removeFollower(currentUid = "uid-1", followerUid = "f-1")

            verify(exactly = 1) { transaction.delete(followerDocRef) }
            verify(exactly = 1) { transaction.delete(followingDocRef) }
            assertEquals(emptySet<String>(), repository.followerUidsFlow.value)
        }

    // -------------------------------------------------------------------------
    // observeFollowingUids & observeFollowerUids (real-time snapshot listeners)
    // -------------------------------------------------------------------------

    @Test
    fun `observeFollowingUids streams real-time following snapshot updates and cleans up listener`() =
        runTest(testDispatcher) {
            val currentDocRef: DocumentReference = mockk()
            val followingCol: CollectionReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()

            every { usersCollection.document("uid-1") } returns currentDocRef
            every { currentDocRef.collection("following") } returns followingCol
            every { followingCol.addSnapshotListener(capture(listenerSlot)) } returns registration

            val emissions = mutableListOf<Set<String>>()
            val job = backgroundScope.launch {
                repository.observeFollowingUids("uid-1").collect { emissions.add(it) }
            }
            testDispatcher.scheduler.runCurrent()

            val snap1: QuerySnapshot = mockk {
                every { documents } returns listOf(
                    mockk { every { id } returns "u-1" },
                    mockk { every { id } returns "u-2" }
                )
            }
            listenerSlot.captured.onEvent(snap1, null)
            testDispatcher.scheduler.runCurrent()

            assertEquals(listOf(setOf("u-1", "u-2")), emissions)
            assertEquals(setOf("u-1", "u-2"), repository.followingUidsFlow.value)

            val snap2: QuerySnapshot = mockk {
                every { documents } returns listOf(
                    mockk { every { id } returns "u-1" }
                )
            }
            listenerSlot.captured.onEvent(snap2, null)
            testDispatcher.scheduler.runCurrent()

            assertEquals(listOf(setOf("u-1", "u-2"), setOf("u-1")), emissions)
            assertEquals(setOf("u-1"), repository.followingUidsFlow.value)

            job.cancel()
            testDispatcher.scheduler.advanceTimeBy(5_001L)
            testDispatcher.scheduler.runCurrent()
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `observeFollowerUids streams real-time follower snapshot updates and cleans up listener`() =
        runTest(testDispatcher) {
            val currentDocRef: DocumentReference = mockk()
            val followersCol: CollectionReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()

            every { usersCollection.document("uid-1") } returns currentDocRef
            every { currentDocRef.collection("followers") } returns followersCol
            every { followersCol.addSnapshotListener(capture(listenerSlot)) } returns registration

            val emissions = mutableListOf<Set<String>>()
            val job = backgroundScope.launch {
                repository.observeFollowerUids("uid-1").collect { emissions.add(it) }
            }
            testDispatcher.scheduler.runCurrent()

            val emptySnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
            listenerSlot.captured.onEvent(emptySnap, null)
            testDispatcher.scheduler.runCurrent()

            assertEquals(listOf(emptySet<String>()), emissions)
            assertTrue(repository.followerUidsFlow.value.isEmpty())

            val followSnap: QuerySnapshot = mockk {
                every { documents } returns listOf(
                    mockk { every { id } returns "f-1" }
                )
            }
            listenerSlot.captured.onEvent(followSnap, null)
            testDispatcher.scheduler.runCurrent()

            assertEquals(listOf(emptySet(), setOf("f-1")), emissions)
            assertEquals(setOf("f-1"), repository.followerUidsFlow.value)

            job.cancel()
            testDispatcher.scheduler.advanceTimeBy(5_001L)
            testDispatcher.scheduler.runCurrent()
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `observeFollowingUids and observeFollowerUids emit emptySet immediately when currentUid is blank`() =
        runTest {
            val followingResult = repository.observeFollowingUids("").first()
            val followerResult = repository.observeFollowerUids("").first()

            assertTrue(followingResult.isEmpty())
            assertTrue(followerResult.isEmpty())
        }

    // -------------------------------------------------------------------------
    // Bio validation, own-username shortcut, and profile seeding
    // -------------------------------------------------------------------------

    @Test
    fun `checkBioValidation delegates directly to bioValidator`() {
        every { bioValidator("valid bio") } returns BioValidationResult.CORRECT
        every { bioValidator("too long") } returns BioValidationResult.TOO_LONG

        assertEquals(BioValidationResult.CORRECT, repository.checkBioValidation("valid bio"))
        assertEquals(BioValidationResult.TOO_LONG, repository.checkBioValidation("too long"))
    }

    @Test
    fun `completeOnboarding and updateUserProfile emit BioError when bioValidator rejects bio`() =
        runTest {
            every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT
            every { bioValidator("bad bio") } returns BioValidationResult.TOO_MANY_LINES

            repository.completeOnboarding(
                uid = "uid-1",
                email = "alex@example.com",
                username = "alex",
                displayName = null,
                bio = "bad bio",
                dateOfBirthMillis = 961027200000L,
                country = "Romania"
            ).test {
                assertEquals(
                    OnboardingResponse.BioError(BioValidationResult.TOO_MANY_LINES),
                    awaitItem()
                )
                awaitComplete()
            }

            repository.updateUserProfile(
                uid = "uid-1",
                oldUsername = "alex",
                newUsername = "alex",
                displayName = null,
                bio = "bad bio",
                country = "Romania",
                photoUrl = null
            ).test {
                assertEquals(
                    UpdateProfileResponse.BioError(BioValidationResult.TOO_MANY_LINES),
                    awaitItem()
                )
                awaitComplete()
            }

            verify(exactly = 0) { firestore.runTransaction<Any?>(any()) }
        }

    @Test
    fun `checkUsernameAvailable returns CORRECT immediately when matching cached own username case-insensitively`() =
        runTest {
            val ownProfile = UserProfile(
                uid = "uid-1",
                username = "Alex",
                onboardingCompleted = true
            )
            repository.seedProfile(ownProfile)
            every { usernameValidator("alex") } returns UsernameValidationResult.CORRECT

            val result = repository.checkUsernameAvailable(username = "alex", currentUid = "uid-1")

            assertEquals(UsernameValidationResult.CORRECT, result)
            verify(exactly = 0) { usernamesCollection.document(any()) }
        }

    @Test
    fun `seedProfile and seedProfileSummary populate cache without overwriting existing entries`() {
        val fullProfile = UserProfile(
            uid = "uid-1",
            username = "alex",
            displayName = "Alex Full",
            bio = "Original bio",
            onboardingCompleted = true
        )

        repository.seedProfile(fullProfile)
        assertEquals(fullProfile, repository.getCachedUserProfile("uid-1"))

        // Second seedProfile or seedProfileSummary for the same uid must not overwrite richer data
        repository.seedProfile(fullProfile.copy(displayName = "Overwritten"))
        repository.seedProfileSummary(
            uid = "uid-1",
            username = "alex",
            displayName = "Summary Name",
            photoUrl = "https://example.com"
        )
        assertEquals("Alex Full", repository.getCachedUserProfile("uid-1")?.displayName)

        // seedProfileSummary populates cache for an uncached uid
        repository.seedProfileSummary(
            uid = "uid-2",
            username = "sam",
            displayName = "Sam",
            photoUrl = "https://example.com"
        )
        val seededSummary = repository.getCachedUserProfile("uid-2")
        assertEquals("sam", seededSummary?.username)
        assertEquals("Sam", seededSummary?.displayName)
        assertEquals("https://example.com", seededSummary?.photoUrl)
        assertTrue(seededSummary?.onboardingCompleted == true)
    }
}