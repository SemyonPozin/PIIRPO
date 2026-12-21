package service;

import domain.Customer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import repository.StoragePaths;

import java.io.EOFException;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.InputMismatchException;
import java.util.List;
import java.util.Scanner;

public class CustomerService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CustomerService.class);


    private List<Customer> getCustomers() {
        System.out.println("[CustomerService] Reading customers from: " + StoragePaths.customersFile());

        try (ObjectInputStream ois = new ObjectInputStream(
                new FileInputStream(StoragePaths.customersFile())
        )) {
            List<Customer> customers = (List<Customer>) ois.readObject();

            System.out.println(
                    "[CustomerService] Successfully loaded "
                            + customers.size()
                            + " customer(s)"
            );

            return customers;

        } catch (FileNotFoundException ex) {
            System.out.println(
                    "[CustomerService] Customers file not found. Starting with empty list."
            );
            return new ArrayList<>();

        } catch (EOFException ex) {
            System.out.println(
                    "[CustomerService] Customers file is empty. Starting with empty list."
            );
            return new ArrayList<>();

        } catch (ClassNotFoundException ex) {
            LOGGER.error("Не удалось прочитать покупателей: несовместимый формат файла", ex);
            return new ArrayList<>();

        } catch (IOException ex) {
            LOGGER.error("Не удалось прочитать файл покупателей {}", StoragePaths.customersFile(), ex);
            return new ArrayList<>();
        }
    }

    private boolean saveCustomers(List<Customer> customers) {
        try (ObjectOutputStream oos = new ObjectOutputStream(
                new FileOutputStream(StoragePaths.customersFile())
        )) {
            oos.writeObject(customers);

            System.out.println(
                    "[CustomerService] Customers successfully saved."
            );
            return true;

        } catch (IOException ex) {
            LOGGER.error("Не удалось сохранить покупателей в {}", StoragePaths.customersFile(), ex);
            return false;
        }
    }

    public boolean topUp(Customer customer) {
        Scanner scanner = new Scanner(System.in);
        System.out.println("введите сколько хотите положить");
        double amount;
        try {
            amount = scanner.nextDouble();
        } catch (InputMismatchException ex) {
            System.out.println("Некорректная сумма");
            return false;
        }
        if (amount <= 0) {
            System.out.println("Сумма должна быть больше нуля");
            return false;
        }

        double previousBalance = customer.getBalance();
        customer.setBalance(previousBalance + amount);

        List<Customer> customers = getCustomers();
        boolean updated = false;
        for (int i = 0; i < customers.size(); i++) {
            if (customer.getId() != null && customer.getId().equals(customers.get(i).getId())) {
                customers.set(i, customer);
                updated = true;
                break;
            }
        }
        if (!updated) {
            customers.add(customer);
        }

        if (!saveCustomers(customers)) {
            customer.setBalance(previousBalance);
            return false;
        }

        System.out.println("ваш текущий баланс " + customer.getBalance());
        return true;
    }

    public Customer login(String name) {
        List<Customer> customers = getCustomers();

        Customer loggedCustomer = customers.stream()
                .filter(c -> c.name.equals(name))
                .findFirst()
                .orElse(null);

        if (loggedCustomer != null) {
            return loggedCustomer;
        }

        System.out.println(
                "[CustomerService] Customer not found. Creating new customer."
        );

        Customer newUser = new Customer(
                customers.size() + 1,
                name
        );
        customers.add(newUser);
        saveCustomers(customers);

        System.out.println(
                "[CustomerService] New customer created: "
                        + newUser.name
                        + " (id=" + newUser.id + ")"
        );

        return newUser;
    }
}
